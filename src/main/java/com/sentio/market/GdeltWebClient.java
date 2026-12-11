package com.sentio.market;

import io.netty.channel.ChannelOption;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.Http11SslContextSpec;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;
import java.net.URI;
import java.util.Set;

/** Isolated, disposable HTTPS client for the one-shot GDELT operator command. */
public final class GdeltWebClient implements AutoCloseable {
    private final ConnectionProvider connections;
    private final WebClient client;
    private final Settings settings;

    public GdeltWebClient(Settings settings) {
        this(settings, URI.create("https://api.gdeltproject.org"), 256 * 1024);
    }

    public static GdeltWebClient articleListFeed(Settings settings) {
        return new GdeltWebClient(settings, URI.create("https://data.gdeltproject.org"), 4 * 1024 * 1024);
    }

    private GdeltWebClient(Settings settings, URI base, int maximumBodyBytes) {
        if (!"https".equals(base.getScheme()) || !Set.of("api.gdeltproject.org",
                "data.gdeltproject.org").contains(base.getHost()))
            throw new IllegalArgumentException("Unexpected GDELT host");
        this.settings = settings;
        connections = ConnectionProvider.create("gdelt-one-shot", 1);
        HttpClient http = HttpClient.create(connections)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, Math.toIntExact(settings.connectTimeout().toMillis()))
                .secure(ssl -> ssl.sslContext(Http11SslContextSpec.forClient())
                        .handshakeTimeout(settings.handshakeTimeout()))
                .followRedirect(false)
                .responseTimeout(settings.responseTimeout());
        client = WebClient.builder().baseUrl(base.toString())
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(maximumBodyBytes))
                .clientConnector(new ReactorClientHttpConnector(http)).build();
    }

    public WebClient client() { return client; }
    public Duration deadline() { return settings.overallDeadline(); }

    @Override
    public void close() {
        connections.disposeLater().block(Duration.ofSeconds(5));
    }

    public record Settings(Duration connectTimeout, Duration handshakeTimeout,
                           Duration responseTimeout, Duration overallDeadline) {
        public Settings {
            check(connectTimeout, 1, 15, "connect");
            check(handshakeTimeout, 5, 40, "handshake");
            check(responseTimeout, 5, 40, "response");
            check(overallDeadline, 10, 90, "overall");
            if (overallDeadline.compareTo(connectTimeout.plus(handshakeTimeout)) <= 0)
                throw new IllegalArgumentException("Overall deadline must exceed connect plus handshake bounds");
        }

        public static Settings fromSystemProperties() {
            return new Settings(seconds("sentio.gdelt.connectTimeoutSeconds", 5),
                    seconds("sentio.gdelt.handshakeTimeoutSeconds", 25),
                    seconds("sentio.gdelt.responseTimeoutSeconds", 20),
                    seconds("sentio.gdelt.overallDeadlineSeconds", 55));
        }

        private static Duration seconds(String key, int fallback) {
            return Duration.ofSeconds(Integer.getInteger(key, fallback));
        }

        private static void check(Duration value, long min, long max, String name) {
            if (value == null || value.compareTo(Duration.ofSeconds(min)) < 0
                    || value.compareTo(Duration.ofSeconds(max)) > 0)
                throw new IllegalArgumentException("Invalid GDELT " + name + " timeout");
        }
    }
}
