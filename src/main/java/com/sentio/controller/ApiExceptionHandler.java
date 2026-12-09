package com.sentio.controller;

import com.sentio.model.ApiError;
import com.sentio.service.TickerApiException;
import com.sentio.service.NewsQueryException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(TickerApiException.class)
    public ResponseEntity<ApiError> handleTickerError(TickerApiException exception) {
        return ResponseEntity.status(exception.getStatus())
                .body(new ApiError(exception.getCode(), exception.getMessage()));
    }

    @ExceptionHandler(NewsQueryException.class)
    public ResponseEntity<ApiError> handleNewsQueryError(NewsQueryException exception) {
        return ResponseEntity.status(exception.getStatus())
                .body(new ApiError(exception.getCode(), exception.getMessage()));
    }
}
