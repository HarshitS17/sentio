package com.sentio.service;

import org.springframework.http.HttpStatus;

public class NewsQueryException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public NewsQueryException(String code, String message) {
        super(message);
        this.status = HttpStatus.BAD_REQUEST;
        this.code = code;
    }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
}
