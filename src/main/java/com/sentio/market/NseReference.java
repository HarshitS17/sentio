package com.sentio.market;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Only reviewed bytes may carry the production catalog date and exchange provenance. */
enum NseReference {
    CATALOG("nse-pilot-2026-11-18.csv", "catalog.csv",
            "a57aa673e4440ebbd94513d798172349a3cae7ed6a0b051acec1cc163f6685ef"),
    CALENDAR("nse-cm-sessions-2026.csv", "calendar.csv",
            "b7e11fd1383febbb670638b8fa569449a9e5f3c23280fa63462ff3b4480c46b3");

    private final String filename;
    private final String fixture;
    private final String expectedHash;

    NseReference(String filename, String fixture, String expectedHash) {
        this.filename = filename;
        this.fixture = fixture;
        this.expectedHash = expectedHash;
    }

    static boolean synthetic() {
        return Boolean.getBoolean("sentio.syntheticReferences")
                && !Boolean.parseBoolean(System.getenv("SENTIO_GDELT_LIVE_SMOKE"))
                && !Boolean.parseBoolean(System.getenv("SENTIO_GDELT_FEED_LIVE_SMOKE"))
                && !Boolean.parseBoolean(System.getenv("SENTIO_GDELT_FEED_REPLAY_ONLY"));
    }

    InputStream open() {
        if (synthetic()) {
            var stream = NseReference.class.getResourceAsStream("/synthetic-nse/" + fixture);
            if (stream == null) throw new IllegalStateException("Missing synthetic test resource " + fixture);
            return stream;
        }
        String directory = System.getenv().getOrDefault("SENTIO_NSE_REFERENCE_DIR", "src/main/resources/market");
        return reviewed(Path.of(directory));
    }

    InputStream reviewed(Path directory) {
        Path path = directory.resolve(filename);
        try {
            byte[] bytes = Files.readAllBytes(path);
            if (!expectedHash.equals(HistoricalMarketCsv.sha(bytes)))
                throw new IllegalArgumentException("Unreviewed NSE reference checksum for " + path);
            return new ByteArrayInputStream(bytes);
        } catch (IOException e) {
            throw new IllegalArgumentException("Missing or unreadable reviewed NSE reference " + path
                    + ". Set SENTIO_NSE_REFERENCE_DIR to the approved local directory.", e);
        }
    }

    String digest() {
        try (var stream = open()) {
            return HistoricalMarketCsv.sha(stream.readAllBytes());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot fingerprint NSE reference " + filename, e);
        }
    }
}
