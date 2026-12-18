package com.invoca.insights.api;

/** The client sent something unusable (for example an unparseable instant). Mapped to HTTP 400 with {error}. */
public class BadRequestException extends RuntimeException {
    /** @param message safe to show to the client; becomes the {@code error} field of the 400 response */
    public BadRequestException(String message) {
        super(message);
    }
}
