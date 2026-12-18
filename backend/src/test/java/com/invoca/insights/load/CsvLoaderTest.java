package com.invoca.insights.load;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Edge cases of the CSV reader. */
class CsvLoaderTest {

    private static final String HEADER = "call_id,started_at,ended_at,duration_seconds,caller_number_hash,tracking_number,"
            + "campaign_id,marketing_channel,location_id,answered,outcome,revenue_usd,agent_id,updated_at\n";

    @Test
    void aCallsFileWithNoRowsFailsLoudlyInsteadOfServingAnEmptyDashboard(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("calls.csv"), HEADER);
        assertThrows(IllegalStateException.class, () -> CsvLoader.readCalls(dir));
    }
}
