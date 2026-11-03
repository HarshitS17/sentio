# ══════════════════════════════════════════════════════════════════════════════
# STAGE 1 — Build
# ══════════════════════════════════════════════════════════════════════════════
# maven:3.9-eclipse-temurin-21 is multi-arch (amd64 + arm64), so the same Dockerfile
# builds on the ARM64 Oracle Always Free instance without an emulator.
FROM maven:3.9-eclipse-temurin-21 AS builder

WORKDIR /build

# ── WHY DEPENDENCY CACHING IS SPLIT INTO TWO LAYERS ────────────────────────────
# Copying pom.xml alone and resolving dependencies first means Docker can reuse
# the cached ~/.m2 layer on every source-only change. If we copied the sources
# first, any edit to a .java file would invalidate the dependency layer and force
# a full re-download of the entire dependency tree on every build.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# Sources are copied after dependency resolution so the cache above survives edits.
COPY src ./src

# -DskipTests: unit tests require live Kafka + Redis (see SentioApplicationTests),
# which a build container has no access to. Tests run in CI / on the host instead.
RUN mvn -B -q clean package -DskipTests

# ══════════════════════════════════════════════════════════════════════════════
# STAGE 2 — Runtime
# ══════════════════════════════════════════════════════════════════════════════
# Alpine gives us a ~180MB image and a non-root user, versus ~450MB for a
# Debian-slim JRE. The app needs no native GUI/native-lib dependencies.
FROM eclipse-temurin:21-jre-alpine AS runtime

# curl is used by the compose healthcheck below to probe /api/health.
# wget is already present in busybox, so we only need curl for -f semantics.
RUN apk add --no-cache curl \
    && addgroup -S sentio \
    && adduser -S -G sentio sentio

WORKDIR /app

# Copy only the packaged jar out of the build stage — no Maven, no sources.
COPY --from=builder /build/target/sentio-*.jar app.jar

# Run as an unprivileged user: the process has no need for root, and a container
# escape should not start as root on the host.
USER sentio

# 8080 is the port the app binds; the Caddy reverse-proxy container is the only
# thing that publishes it to the host.
EXPOSE 8080

# ── WHY MaxRAMPercentage INSTEAD OF A FIXED -Xmx ──────────────────────────────
# A fixed heap (e.g. -Xmx512m) is wrong on the 12GB OCI box and on a 2GB laptop
# with the same image. MaxRAMPercentage makes the JVM size its heap from whatever
# cgroup memory limit Docker actually applied, so one image works everywhere.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

# Container-level healthcheck. Compose also defines one, but having it here means
# `docker run` without --compose still reports a sane health status.
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD curl -fsS http://localhost:8080/api/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]