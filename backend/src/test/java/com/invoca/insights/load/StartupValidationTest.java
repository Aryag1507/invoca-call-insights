package com.invoca.insights.load;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** AC-12.2 and AC-12.4 on the real CSVs. A distinct property forces a fresh context, so startup is observed here. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = "test.fresh-context=startup-validation")
class StartupValidationTest {

    private static final Path DATA = Path.of("../data");
    private static String checksumBefore;

    @BeforeAll
    static void checksum() throws Exception {
        checksumBefore = checksums();
    }

    private static String checksums() throws Exception {
        StringBuilder sb = new StringBuilder();
        try (Stream<Path> files = Files.list(DATA)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".csv")).sorted().toList()) {
                sb.append(p.getFileName()).append('=')
                        .append(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))))
                        .append('\n');
            }
        }
        return sb.toString();
    }

    @Test
    void ac_12_2_realDataHasZeroViolations() throws Exception {
        Map<String, Integer> r = DataValidator.validate(CsvLoader.readCalls(DATA),
                CsvLoader.readCampaignChannels(DATA), CsvLoader.readLocationIds(DATA));
        assertEquals(DataValidator.CHECKS, List.copyOf(r.keySet()));
        r.forEach((check, n) -> assertEquals(0, n, check));
    }

    @Test
    void ac_12_2_startupLogsOneCountLinePerCheck(CapturedOutput out) {
        Pattern p = Pattern.compile("validation check=(\\w+) violations=(\\d+)");
        Matcher m = p.matcher(out.getAll());
        java.util.Map<String, String> seen = new java.util.LinkedHashMap<>();
        while (m.find()) seen.put(m.group(1), m.group(2));
        assertEquals(DataValidator.CHECKS, List.copyOf(seen.keySet()));
        seen.values().forEach(v -> assertEquals("0", v));
    }

    @Test
    void ac_12_4_csvFilesAreUnchangedByStartup() throws Exception {
        assertEquals(checksumBefore, checksums());
    }
}
