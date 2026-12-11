package com.sentio.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/** Creates deterministic article IDs without inventing source URLs or timestamps. */
public final class ArticleIdentity {
    private ArticleIdentity() {}

    public static String create(String ticker, String sourceUrl, String title, java.time.Instant publishedAt) {
        String identity = sourceUrl != null && !sourceUrl.isBlank()
                ? "url\n" + sourceUrl.trim()
                : "title\n" + (title == null ? "" : title.trim().toLowerCase(Locale.ROOT))
                    + "\npublished\n" + (publishedAt == null ? "" : publishedAt.toString());
        String input = (ticker == null ? "" : ticker.trim().toUpperCase(Locale.ROOT)) + "\n" + identity;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", impossible);
        }
    }
}
