package com.sentio.market;

import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.dataformat.csv.CsvFactory;
import com.fasterxml.jackson.dataformat.csv.CsvParser;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

final class HistoricalMarketCsv {
    enum Type {
        PRICE("trade_date,currency,volume_unit,open,high,low,close,volume,turnover_inr"),
        ACTION("action_id,action_type,event_date,announcement_date,record_date,effective_date,effective_at,new_shares,old_shares,cash_per_share,currency"),
        DISCLOSURE("document_id,document_url,title,category");

        final List<String> columns;
        Type(String fields) {
            columns = List.of(("source,kind,symbol,isin,revision,published_at,corrected_at," + fields).split(","));
        }
    }

    record Row(int number, String key, int revision, String securityKey, Map<String,String> fields) {
        String get(String field) { return fields.get(field); }
    }
    record Batch(String sha256, String originalSha256, String mapping, Type type, List<Row> rows) {}
    static Map<String,String> validationEvidence() {
        return Map.of("schema","historical-csv-v1","catalog_sha256",NseReference.CATALOG.digest(),
                "calendar_sha256",NseReference.CALENDAR.digest(),"calendar_year","2026",
                "reference_kind",NseReference.synthetic() ? "SYNTHETIC" : "REVIEWED");
    }
    static final int MAX_BYTES = 2 * 1024 * 1024;
    private final Map<String, NseSecurityCatalog.NseSecurity> securities = new HashMap<>();
    private final NseExchangeCalendar calendar = new NseExchangeCalendar();

    HistoricalMarketCsv() {
        new IndiaFirstIssuerMatcher(new NseSecurityCatalog(), new SecurityRelevance()).enabled()
                .forEach(s -> securities.put(s.symbol(), s));
    }

    Batch read(Path path, Type type, HistoricalImportPolicy policy) throws IOException {
        return read(path,type,policy,null,"DIRECT_CANONICAL");
    }

    private static byte[] readBytes(Path path) throws IOException {
        if (!path.getFileName().toString().endsWith(".csv") || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw invalid("Regular local .csv file required");
        byte[] bytes;
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            bytes = in.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) throw invalid("File exceeds 2 MiB");
        return bytes;
    }

    Batch read(Path path, Type type, HistoricalImportPolicy policy, Path original, String mapping) throws IOException {
        byte[] bytes = readBytes(path);
        String fileSha = sha(bytes);
        String originalSha = fileSha;
        if (original != null) {
            if (!mapping.matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,119}") || mapping.equals("DIRECT_CANONICAL"))
                throw invalid("A reviewed mapping reference is required for converted CSV");
            byte[] originalBytes = readBytes(original);
            validateOriginal(originalBytes);
            originalSha = sha(originalBytes);
        }
        String data = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        var rows = new ArrayList<Row>();
        var keys = new HashSet<String>();
        try (var csv = new CsvFactory().createParser(data)) {
            if (csv.nextToken() != JsonToken.START_ARRAY || !cells(csv,type.columns.size()).equals(type.columns))
                throw invalid("Unexpected header or column order for " + type);
            while (csv.nextToken() != null) {
                int number = rows.size() + 2;
                if (rows.size() == 5000) throw invalid("Maximum 5000 rows");
                try {
                    var values = cells(csv,type.columns.size());
                    if (values.size() != type.columns.size()) throw invalid("Unexpected column count");
                    var fields = new TreeMap<String,String>();
                    for (int i = 0; i < values.size(); i++) fields.put(type.columns.get(i), values.get(i));
                    Row row = validate(number, type, policy, fields);
                    if (!keys.add(row.key)) throw invalid("Duplicate or conflicting source record within file");
                    rows.add(row);
                } catch (RuntimeException error) {
                    throw invalid("CSV record " + number + ": " + error.getMessage());
                }
            }
        }
        if (rows.isEmpty()) throw invalid("File contains no records");
        return new Batch(fileSha, originalSha, mapping, type, List.copyOf(rows));
    }

    // The upstream file supplies byte provenance. Its mapping is an operator attestation.
    private static void validateOriginal(byte[] bytes) throws IOException {
        String data = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        try (var csv = new CsvFactory().createParser(data)) {
            int count = 0;
            while (csv.nextToken() != null) {
                if (++count > 5001) throw invalid("Original CSV exceeds row limit");
                if (cells(csv,128).isEmpty()) throw invalid("Empty original CSV row");
            }
            if (count < 2) throw invalid("Original CSV requires a header and data");
        }
    }

    private static List<String> cells(CsvParser csv, int limit) throws IOException {
        var values = new ArrayList<String>();
        while (csv.nextToken() != JsonToken.END_ARRAY) {
            if (csv.currentToken() != JsonToken.VALUE_STRING || values.size() >= limit)
                throw invalid("Unexpected CSV field");
            String value = csv.getText();
            if (value.length() > 1000 || !value.equals(value.strip()) || value.chars().anyMatch(Character::isISOControl)
                    || (!value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0))
                throw invalid("Unsafe cell or surrounding whitespace in column " + (values.size()+1));
            values.add(value);
        }
        return values;
    }

    private Row validate(int number, Type type, HistoricalImportPolicy policy, Map<String,String> f) {
        var s = securities.get(f.get("symbol"));
        if (!policy.source().equals(f.get("source")) || !policy.kind().equals(f.get("kind")))
            throw invalid("Source or provenance kind disagrees with grant");
        if (s == null || !s.isin().equals(f.get("isin")) || !policy.symbols().contains(s.symbol()))
            throw invalid("Unverified symbol/ISIN or issuer outside grant");
        String revisionText = f.get("revision");
        if (!revisionText.matches("[1-9][0-9]{0,8}")) throw invalid("Invalid revision");
        OffsetDateTime publication = timestamp(f, "published_at");
        OffsetDateTime correction = timestamp(f, "corrected_at");
        if (correction != null && publication != null && correction.isBefore(publication))
            throw invalid("Correction precedes publication");
        String id = switch (type) {
            case PRICE -> price(f, publication, correction);
            case ACTION -> action(f);
            case DISCLOSURE -> disclosure(f, policy);
        };
        return new Row(number, type + "/" + s.isin() + "/" + id, Integer.parseInt(revisionText),
                s.canonicalKey(), Collections.unmodifiableMap(f));
    }

    private String price(Map<String,String> f, OffsetDateTime pub, OffsetDateTime correction) {
        LocalDate day = date(f,"trade_date");
        var status = calendar.status(day);
        if (status != NseExchangeCalendar.SessionStatus.REGULAR && status != NseExchangeCalendar.SessionStatus.SPECIAL)
            throw invalid("Unconfirmed trading session");
        if (day.isAfter(LocalDate.now(NseExchangeCalendar.ZONE)) || earlier(pub,day) || earlier(correction,day))
            throw invalid("Trade date inconsistent with availability");
        if (!"INR".equals(f.get("currency")) || !"SHARES".equals(f.get("volume_unit")))
            throw invalid("Expected INR and SHARES");
        BigDecimal open = decimal(f,"open",true), high = decimal(f,"high",true);
        BigDecimal low = decimal(f,"low",true), close = decimal(f,"close",true);
        if (high.compareTo(open.max(close)) < 0 || low.compareTo(open.min(close)) > 0)
            throw invalid("Invalid OHLC range");
        if (!f.get("volume").matches("0|[1-9][0-9]{0,18}")) throw invalid("Invalid volume");
        Long.parseLong(f.get("volume"));
        if (!f.get("turnover_inr").isEmpty()) decimal(f,"turnover_inr",false);
        return day.toString();
    }

    private static boolean earlier(OffsetDateTime time, LocalDate day) {
        return time != null && time.atZoneSameInstant(NseExchangeCalendar.ZONE).toLocalDate().isBefore(day);
    }
    private static String action(Map<String,String> f) {
        String type = f.get("action_type");
        if (!Set.of("SPLIT","BONUS","DIVIDEND","DEMERGER","MERGER","RIGHTS","OTHER").contains(type)
                || !"INR".equals(f.get("currency"))) throw invalid("Unknown action type or currency");
        boolean dated = false;
        for (String key : List.of("event_date","announcement_date","record_date","effective_date")) {
            if (!f.get(key).isEmpty()) { date(f,key); dated = true; }
        }
        if (!f.get("effective_at").isEmpty()) {
            var effective = parseTimestamp(f.get("effective_at"), "effective_at");
            if (!f.get("effective_date").isEmpty() && !effective.atZoneSameInstant(NseExchangeCalendar.ZONE)
                    .toLocalDate().equals(date(f,"effective_date")))
                throw invalid("Effective timestamp disagrees with exchange-local effective date");
            dated = true;
        }
        if (!dated) throw invalid("Action needs a source date");
        boolean ratio = !f.get("old_shares").isEmpty() || !f.get("new_shares").isEmpty();
        if (ratio) {
            if (!Set.of("SPLIT","BONUS","RIGHTS","MERGER").contains(type)) throw invalid("Inapplicable share ratio");
            decimal(f,"new_shares",true);
            decimal(f,"old_shares",true);
        }
        if (!f.get("cash_per_share").isEmpty()) {
            if (!type.equals("DIVIDEND")) throw invalid("Inapplicable cash dividend");
            decimal(f,"cash_per_share",true);
        }
        return identifier(f,"action_id");
    }
    private static String disclosure(Map<String,String> f, HistoricalImportPolicy policy) {
        var source = policy.disclosureRegistry().requireApproved(policy.source());
        if (!source.permittedSymbols().contains(f.get("symbol")) ||
                (source.ownerSymbol()!=null && !source.ownerSymbol().equals(f.get("symbol"))) ||
                !policy.provenance().equals(source.provenanceRef()) || !policy.evidence().equals(source.rightsEvidence()))
            throw invalid("Disclosure grant or source ownership mismatch");
        CorporateEventIngestionService.validateDocument(disclosure(f),source);
        return identifier(f,"document_id");
    }
    static CorporateEventIngestionService.Disclosure disclosure(Map<String,String> f) {
        var category = f.get("category").isEmpty() ? null : FinancialEventClassifier.DisclosureType.valueOf(f.get("category"));
        return new CorporateEventIngestionService.Disclosure(f.get("source"), f.get("document_id"), f.get("document_url"),
                f.get("symbol"), f.get("isin"), f.get("title"), category,
                f.get("published_at").isEmpty() ? null : f.get("published_at"), null, f.get("revision"));
    }
    private static String identifier(Map<String,String> f,String key) {
        if (!f.get(key).matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,159}")) throw invalid("Invalid " + key);
        return f.get(key);
    }
    private static LocalDate date(Map<String,String> f,String key) {
        String value = f.get(key);
        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid("Invalid " + key);
        return LocalDate.parse(value);
    }
    private static BigDecimal decimal(Map<String,String> f, String key, boolean positive) {
        String value = f.get(key);
        if (!value.matches("(0|[1-9][0-9]{0,13})(\\.[0-9]{1,6})?")) throw invalid("Invalid decimal in " + key);
        var result = new BigDecimal(value);
        if (positive && result.signum()<=0) throw invalid(key + " must be positive");
        f.put(key,result.stripTrailingZeros().toPlainString());
        return result;
    }
    private static OffsetDateTime timestamp(Map<String,String> f,String key) {
        String text = f.get(key);
        if (text.isEmpty()) return null;
        OffsetDateTime parsed = parseTimestamp(text,key);
        if (parsed.toInstant().isAfter(java.time.Instant.now())) throw invalid("Future " + key);
        return parsed;
    }
    private static OffsetDateTime parseTimestamp(String text,String key) {
        if (!text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,6})?(Z|[+-][0-9]{2}:[0-9]{2})"))
            throw invalid("Invalid offset timestamp " + key);
        return OffsetDateTime.parse(text);
    }
    static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static IllegalArgumentException invalid(String reason) { return new IllegalArgumentException(reason); }
}
