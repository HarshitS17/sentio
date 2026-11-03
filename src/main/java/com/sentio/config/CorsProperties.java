package com.sentio.config;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * Reads the deployment variables directly and parses the comma-separated origin
 * list before it is applied to WebFlux CORS rules.
 */
@Component
@Getter
public class CorsProperties {

    /**
     * Origins permitted to call /api/**, as one comma-separated string.
     *
     * e.g. "http://localhost:3000,https://sentio-ui.vercel.app"
     */
    @Value("${CORS_ALLOWED_ORIGINS:http://localhost:3000,http://127.0.0.1:3000}")
    private String allowedOrigins;

    /**
     * Max-Age (seconds) browsers may cache the CORS preflight result.
     * 3600 avoids a preflight round-trip on every SSE reconnect.
     */
    @Value("${CORS_MAX_AGE:3600}")
    private long maxAge;

    /**
     * Splits {@link #allowedOrigins} into a clean list, trimming whitespace and
     * dropping blanks so a trailing comma in the env var ("a,b,") doesn't
     * produce an empty origin that Spring would reject at startup.
     */
    public List<String> resolveAllowedOrigins() {
        return Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();
    }
}
