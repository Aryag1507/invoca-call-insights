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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Loads the three CSV files from the data directory into the in-memory database at startup, computes the event flags,
 * then runs the data checks. The files are only ever opened for reading. All 5,411 call rows are
 * kept: a call's versions are history, not duplicates.
 */
@Component
public class CsvLoader implements InitializingBean {

    // Marks each call's first version (by updated_at, then file order): the moment the call exists, and the feed's
    // "call received" event. Written as MERGE ... USING because H2 re-ran the window query for every row with
    // UPDATE ... WHERE IN (...), which took 45 s instead of milliseconds.
    private static final String FIRST_VERSION = """
            MERGE INTO call_versions t USING (
              SELECT row_seq FROM (
                SELECT row_seq, ROW_NUMBER() OVER (PARTITION BY call_id ORDER BY updated_at, row_seq) rn
                FROM call_versions) WHERE rn = 1) s
            ON t.row_seq = s.row_seq
            WHEN MATCHED THEN UPDATE SET is_first_version = TRUE""";

    // Marks the "outcome resolved" event: the first version with an outcome, on a call whose first version had none.
    // Flags depend only on version order, never on asOf, so they are computed once at load.
    private static final String RESOLUTION_VERSION = """
            MERGE INTO call_versions t USING (
              SELECT r.row_seq FROM (
                SELECT row_seq, call_id, ROW_NUMBER() OVER (PARTITION BY call_id ORDER BY updated_at, row_seq) rn
                FROM call_versions WHERE outcome IS NOT NULL) r
              JOIN call_versions f ON f.call_id = r.call_id AND f.is_first_version
              WHERE r.rn = 1 AND f.outcome IS NULL) s
            ON t.row_seq = s.row_seq
            WHEN MATCHED THEN UPDATE SET is_resolution_version = TRUE""";

    private static final Logger log = LoggerFactory.getLogger(CsvLoader.class);

    private final JdbcTemplate jdbc;
    private final Path dataDir;

    /** @param dataDir directory holding the three CSV files ({@code app.data-dir}, default {@code ../data}) */
    public CsvLoader(JdbcTemplate jdbc, @Value("${app.data-dir}") String dataDir) {
        this.jdbc = jdbc;
        this.dataDir = Path.of(dataDir);
    }

    /**
     * Runs while the bean is created, which is before the web server starts, so no request can ever see a
     * half-loaded database. (An ApplicationRunner would run after the server is already accepting requests.)
     */
    @Override
    public void afterPropertiesSet() throws IOException {
        for (CSVRecord r : read(dataDir, "campaigns.csv")) {
            jdbc.update("INSERT INTO campaigns VALUES (?,?,?,?)",
                    r.get("campaign_id"), r.get("name"), r.get("channel"), new BigDecimal(r.get("daily_budget_usd")));
        }
        for (CSVRecord r : read(dataDir, "locations.csv")) {
            jdbc.update("INSERT INTO locations VALUES (?,?,?)",
                    r.get("location_id"), r.get("name"), r.get("timezone"));
        }
        List<CallVersionRow> rows = readCalls(dataDir);
        for (CallVersionRow c : rows) {
            jdbc.update("""
                    INSERT INTO call_versions (row_seq, call_id, started_at, ended_at, duration_seconds, caller_hash, tracking_number,
                      campaign_id, channel, location_id, answered, outcome, revenue, agent_id, updated_at)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                    c.rowSeq(), c.callId(), utc(c.startedAt()), utc(c.endedAt()), c.durationSeconds(),
                    c.callerHash(), c.trackingNumber(), c.campaignId(), c.channel(), c.locationId(), c.answered(), c.outcome(),
                    c.revenue(), c.agentId(), utc(c.updatedAt()));
        }
        jdbc.update(FIRST_VERSION);
        jdbc.update(RESOLUTION_VERSION);

        DataValidator.validate(rows, readCampaignChannels(dataDir), readLocationIds(dataDir)).forEach((check, n) -> {
            if (n > 0) log.warn("validation check={} violations={}", check, n);
            else log.info("validation check={} violations={}", check, n);
        });
    }

    /**
     * Parses {@code calls.csv}, one {@link CallVersionRow} per file row, numbered from 1 in file order.
     *
     * @throws IllegalStateException if the file has no data rows (refuse to serve an empty dashboard)
     */
    public static List<CallVersionRow> readCalls(Path dir) throws IOException {
        List<CallVersionRow> rows = new ArrayList<>();
        int seq = 0;
        List<CSVRecord> records = read(dir, "calls.csv");
        if (records.isEmpty()) throw new IllegalStateException("calls.csv has no rows: refusing to serve an empty dashboard");
        for (CSVRecord r : records) {
            rows.add(new CallVersionRow(++seq, r.get("call_id"), Instant.parse(r.get("started_at")),
                    Instant.parse(r.get("ended_at")), Integer.parseInt(r.get("duration_seconds")),
                    r.get("caller_number_hash"), r.get("tracking_number"), nul(r.get("campaign_id")), r.get("marketing_channel"),
                    r.get("location_id"), parseBool(r.get("answered")), nul(r.get("outcome")),
                    nul(r.get("revenue_usd")) == null ? null : new BigDecimal(r.get("revenue_usd")),
                    nul(r.get("agent_id")), Instant.parse(r.get("updated_at"))));
        }
        return rows;
    }

    /** Campaign id to channel, from {@code campaigns.csv}; used to check each call's channel. */
    public static Map<String, String> readCampaignChannels(Path dir) throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        for (CSVRecord r : read(dir, "campaigns.csv")) m.put(r.get("campaign_id"), r.get("channel"));
        return m;
    }

    /** The ids in {@code locations.csv}; used to check that every call's office exists. */
    public static Set<String> readLocationIds(Path dir) throws IOException {
        Set<String> s = new LinkedHashSet<>();
        for (CSVRecord r : read(dir, "locations.csv")) s.add(r.get("location_id"));
        return s;
    }

    /** Reads a whole CSV file (header row required) and closes it before returning. */
    private static List<CSVRecord> read(Path dir, String file) throws IOException {
        try (Reader reader = Files.newBufferedReader(dir.resolve(file), StandardCharsets.UTF_8);
             CSVParser parser = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get().parse(reader)) {
            return parser.getRecords();
        }
    }

    /** Strict: only the literals {@code true} and {@code false} are accepted. */
    private static boolean parseBool(String s) {
        if ("true".equals(s)) return true;
        if ("false".equals(s)) return false;
        throw new IllegalArgumentException("answered must be true or false, got: " + s);
    }

    /** An empty CSV cell means "no value": null, never an empty string. */
    private static String nul(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    /** The database stores timestamps as UTC {@code TIMESTAMP WITH TIME ZONE}. */
    private static OffsetDateTime utc(Instant t) {
        return OffsetDateTime.ofInstant(t, ZoneOffset.UTC);
    }
}
