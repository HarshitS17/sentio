package com.sentio.service;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class TickerApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public TickerApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static TickerApiException invalid() {
        return new TickerApiException(HttpStatus.BAD_REQUEST, "INVALID_TICKER", "Ticker symbol is invalid.");
    }

    public static TickerApiException untracked(String ticker) {
        return new TickerApiException(HttpStatus.NOT_FOUND, "TICKER_UNTRACKED", "Ticker " + ticker + " is not tracked.");
    }

    public static TickerApiException unavailable(String ticker, String dataType) {
        return new TickerApiException(HttpStatus.NOT_FOUND, "DATA_UNAVAILABLE",
                dataType + " data is not currently available for tracked ticker " + ticker + ".");
    }

    public static TickerApiException sourceUnavailable(String dataType) {
        return new TickerApiException(HttpStatus.SERVICE_UNAVAILABLE, "DATA_SOURCE_UNAVAILABLE",
                dataType + " data source is temporarily unavailable.");
    }
}
