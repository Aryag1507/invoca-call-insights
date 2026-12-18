package com.invoca.insights.api;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns client errors into the {@code 400 {"error": ...}} body. Deliberately limited to
 * {@link BadRequestException}: a bug elsewhere must surface as a 500, not be mislabelled as the caller's fault.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    /** Maps a {@link BadRequestException} to HTTP 400 with the message in {@code error}. */
    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<Map<String, String>> badRequest(BadRequestException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
    }
}
