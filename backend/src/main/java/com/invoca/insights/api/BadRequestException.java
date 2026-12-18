package com.invoca.insights.api;

/** The client sent something unusable (for example an unparseable instant). Mapped to HTTP 400 with {error}. */
public class BadRequestException extends RuntimeException {
    public BadRequestException(String message) {
        super(message);
    }
}
