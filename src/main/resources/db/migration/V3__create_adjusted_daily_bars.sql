CREATE TABLE adjusted_daily_bars (
    security_key VARCHAR(32) NOT NULL,
    session_date DATE NOT NULL,
    provider VARCHAR(80) NOT NULL,
    open_price NUMERIC(20, 6) NOT NULL CHECK (open_price > 0),
    high_price NUMERIC(20, 6) NOT NULL CHECK (high_price > 0),
    low_price NUMERIC(20, 6) NOT NULL CHECK (low_price > 0),
    close_price NUMERIC(20, 6) NOT NULL CHECK (close_price > 0),
    adjusted_close NUMERIC(20, 6),
    volume BIGINT NOT NULL CHECK (volume >= 0),
    adjustment_method VARCHAR(80),
    adjustment_status VARCHAR(40) NOT NULL,
    source_url TEXT,
    observed_at TIMESTAMPTZ,
    available_at TIMESTAMPTZ NOT NULL,
    first_ingested_at TIMESTAMPTZ NOT NULL,
    last_ingested_at TIMESTAMPTZ NOT NULL,
    quality VARCHAR(20) NOT NULL,
    PRIMARY KEY (security_key, session_date, provider),
    CHECK (high_price >= low_price),
    CHECK (adjusted_close IS NULL OR adjusted_close > 0),
    CHECK ((adjustment_status = 'VERIFIED' AND adjusted_close IS NOT NULL AND adjustment_method IS NOT NULL)
        OR (adjustment_status <> 'VERIFIED' AND adjusted_close IS NULL)),
    CHECK (last_ingested_at >= available_at),
    CHECK (last_ingested_at >= first_ingested_at)
);

CREATE INDEX idx_adjusted_daily_bars_security_date
    ON adjusted_daily_bars (security_key, session_date DESC);
