CREATE TABLE price_ticks (
    event_id VARCHAR(64) PRIMARY KEY,
    ticker VARCHAR(10) NOT NULL,
    price DOUBLE PRECISION NOT NULL CHECK (price > 0),
    price_change DOUBLE PRECISION NOT NULL,
    change_percent DOUBLE PRECISION NOT NULL,
    volume BIGINT NOT NULL CHECK (volume >= 0),
    observed_at TIMESTAMPTZ NOT NULL,
    ingested_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_price_ticks_ticker_time ON price_ticks (ticker, observed_at DESC, event_id DESC);
