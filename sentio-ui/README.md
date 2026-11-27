# Sentio research workspace

The Next.js frontend reads Sentio’s public API from the browser. The overview and directory follow the configured ticker catalog. Security analysis exposes raw price observations, rolling sentiment and article evidence. News supports title, security, sentiment and inclusive UTC publication-date filters. The source selector applies to the loaded pages. The watchlist uses the existing browser-local storage key.

## Local frontend

From the repository root, with Node 22+ and npm available:

```sh
cd sentio-ui
npm ci
NEXT_PUBLIC_API_URL=http://localhost:8080 npm run dev
```

Open [the workspace](http://localhost:3000/dashboard). The frontend starts independently of Spring and provides a retry if a read fails. Use an HTTPS API origin when the frontend is served over HTTPS. NEXT_PUBLIC_API_URL is public and inlined at build time. The default is http://localhost:8080. Keep credentials out of this variable. Fonts and visual assets are local.

## Local API on a fresh development database

Use a local checkout, Docker Compose, the repository's Maven wrapper, JDK 25 (verified) and the Flyway 11 command-line client. Use a dedicated **development database**. The following zsh commands prompt for its password. For an existing development database, supply its existing credentials and name. The compose services and the API run locally.

```zsh
# Start in the repository root.
export DB_USERNAME=sentio_local DB_NAME=sentio
read -rs 'DB_PASSWORD?Development PostgreSQL password: '
export DB_PASSWORD
export APP_EXTERNAL_POLLING_ENABLED=false
export CORS_ALLOWED_ORIGINS=http://localhost:3000,http://127.0.0.1:3000
docker compose up -d --wait postgres zookeeper kafka redis

# Apply the versioned migrations to this development database.
FLYWAY_URL="jdbc:postgresql://127.0.0.1:5432/$DB_NAME" \
FLYWAY_USER="$DB_USERNAME" FLYWAY_PASSWORD="$DB_PASSWORD" \
FLYWAY_LOCATIONS="filesystem:$PWD/src/main/resources/db/migration" flyway migrate

./mvnw spring-boot:run
```

Spring serves the [ticker catalog](http://localhost:8080/api/tickers) and [health report](http://localhost:8080/api/health). A fresh, migrated database can legitimately return empty news and price history. In the local smoke test an unmigrated database produced HTTP 500 for both reads. The four public symbols in the default application configuration and the five India research mappings serve different purposes. The UI always gets its symbols from the public API.

## Production and regression checks

The browser suite starts and stops its own production Next server on loopback. API responses and named stream events are deterministic test fixtures. Screenshots with numerical fixtures include a visible test label. Set the loopback API URL as shown so the mixed-content and disconnected tests exercise a known configuration.

```sh
# From sentio-ui, after npm ci
npm run lint
npx tsc --noEmit
NEXT_TELEMETRY_DISABLED=1 NEXT_PUBLIC_API_URL=http://127.0.0.1:18080 npm run build
npx playwright install chromium
npm test
# Optional regeneration of the browser fixture captures
SENTIO_SCREENSHOT_DIR=../docs/ui-ux/screenshots npm test
```

Chromium installation and initial package installation require a cache or network. Production builds use the installed lockfile dependencies and local fonts. For an ordinary production-mode local session, build with NEXT_PUBLIC_API_URL=http://localhost:8080, then run npm start and open http://localhost:3000.

The [audit](../docs/ui-ux-audit.md), [design system](../docs/ui-ux-design-system.md) and [implementation report](../docs/ui-ux-implementation-report.md) describe the interfaces, measurements and evidence boundaries.
