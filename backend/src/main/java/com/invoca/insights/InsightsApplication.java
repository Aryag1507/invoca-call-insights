package com.invoca.insights;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Call Insights Dashboard backend. Loads the CSVs into an in-memory H2 database at startup and serves two read-only
 * JSON endpoints ({@code /api/meta}, {@code /api/dashboard}).
 */
@SpringBootApplication
public class InsightsApplication {
    /** Pins the JVM time zone to UTC and starts Spring Boot. */
    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(InsightsApplication.class, args);
    }
}
