package com.invoca.insights.load;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Loads data/*.csv into H2 at startup. Files are opened read-only and never written. */
@Component
public class CsvLoader implements ApplicationRunner {

    // MERGE USING evaluates the window query once; UPDATE ... WHERE IN (...) re-ran it per row in H2 (45 s).
    private static final String FIRST_VERSION = """
            MERGE INTO call_versions t USING (
              SELECT row_seq FROM (
                SELECT row_seq, ROW_NUMBER() OVER (PARTITION BY call_id ORDER BY updated_at, row_seq) rn
                FROM call_versions) WHERE rn = 1) s
            ON t.row_seq = s.row_seq
            WHEN MATCHED THEN UPDATE SET is_first_version = TRUE""";

    // First version with an outcome, on a call whose first version has none.
    private static final String RESOLUTION_VERSION = """
            MERGE INTO call_versions t USING (
              SELECT r.row_seq FROM (
                SELECT row_seq, call_id, ROW_NUMBER() OVER (PARTITION BY call_id ORDER BY updated_at, row_seq) rn
                FROM call_versions WHERE outcome IS NOT NULL) r
              JOIN call_versions f ON f.call_id = r.call_id AND f.is_first_version
              WHERE r.rn = 1 AND f.outcome IS NULL) s
            ON t.row_seq = s.row_seq
            WHEN MATCHED THEN UPDATE SET is_resolution_version = TRUE""";

    private final JdbcTemplate jdbc;
    private final Path dataDir;

    public CsvLoader(JdbcTemplate jdbc, @Value("${app.data-dir}") String dataDir) {
        this.jdbc = jdbc;
        this.dataDir = Path.of(dataDir);
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        for (CSVRecord r : read("campaigns.csv")) {
            jdbc.update("INSERT INTO campaigns VALUES (?,?,?,?)",
                    r.get("campaign_id"), r.get("name"), r.get("channel"), new BigDecimal(r.get("daily_budget_usd")));
        }
        for (CSVRecord r : read("locations.csv")) {
            jdbc.update("INSERT INTO locations VALUES (?,?,?)",
                    r.get("location_id"), r.get("name"), r.get("timezone"));
        }
        int seq = 0;
        for (CSVRecord r : read("calls.csv")) {
            jdbc.update("""
                    INSERT INTO call_versions (row_seq, call_id, started_at, ended_at, duration_seconds, caller_hash,
                      tracking_number, campaign_id, channel, location_id, answered, outcome, revenue, agent_id, updated_at)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                    ++seq, r.get("call_id"), ts(r.get("started_at")), ts(r.get("ended_at")),
                    Integer.parseInt(r.get("duration_seconds")), r.get("caller_number_hash"),
                    r.get("tracking_number"), nul(r.get("campaign_id")), r.get("marketing_channel"),
                    r.get("location_id"), Boolean.parseBoolean(r.get("answered")), nul(r.get("outcome")),
                    nul(r.get("revenue_usd")) == null ? null : new BigDecimal(r.get("revenue_usd")),
                    nul(r.get("agent_id")), ts(r.get("updated_at")));
        }
        jdbc.update(FIRST_VERSION);
        jdbc.update(RESOLUTION_VERSION);
    }

    private Iterable<CSVRecord> read(String file) throws IOException {
        try (Reader reader = Files.newBufferedReader(dataDir.resolve(file), StandardCharsets.UTF_8);
             CSVParser parser = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get().parse(reader)) {
            return parser.getRecords();
        }
    }

    private static String nul(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    private static OffsetDateTime ts(String s) {
        return OffsetDateTime.ofInstant(Instant.parse(s), ZoneOffset.UTC);
    }
}
