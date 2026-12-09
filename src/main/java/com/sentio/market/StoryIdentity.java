package com.sentio.market;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Exact, reproducible story identity. Similar headlines are left unmerged. */
public final class StoryIdentity {
    public static final String VERSION = "exact-headline-1";
    private static final Set<String> TRACKING = Set.of("fbclid", "gclid", "mc_cid", "mc_eid", "ref", "source");
    private StoryIdentity() {}

    public static String canonicalUrl(URI url) {
        if (url == null || url.getHost() == null || !("http".equalsIgnoreCase(url.getScheme())
                || "https".equalsIgnoreCase(url.getScheme()))) throw new IllegalArgumentException("HTTP URL required");
        String query = url.getRawQuery() == null ? null : Arrays.stream(url.getRawQuery().split("&"))
                .filter(part -> {
                    String key = part.split("=", 2)[0].toLowerCase(Locale.ROOT);
                    return !key.startsWith("utm_") && !TRACKING.contains(key);
                }).sorted().collect(Collectors.joining("&"));
        if (query != null && query.isEmpty()) query = null;
        String path = url.getRawPath() == null || url.getRawPath().isEmpty() ? "/" : url.getRawPath();
        try {
            return new URI(url.getScheme().toLowerCase(Locale.ROOT), url.getUserInfo(),
                    url.getHost().toLowerCase(Locale.ROOT), url.getPort(), path, query, null).toASCIIString();
        } catch (URISyntaxException error) {
            throw new IllegalArgumentException("Invalid URL", error);
        }
    }

    public static String storyId(String securityKey, String headline, LocalDate date) {
        if (securityKey == null || headline == null || date == null) throw new IllegalArgumentException("Story fields required");
        String normalized = headline.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        if (normalized.isEmpty()) throw new IllegalArgumentException("Empty normalized headline");
        return sha256(VERSION + "\n" + securityKey + "\n" + date + "\n" + normalized);
    }

    private static String sha256(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
}
