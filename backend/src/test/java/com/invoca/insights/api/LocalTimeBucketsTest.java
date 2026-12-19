package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Calls per local hour and day against the real CSVs. The expected counts come from pandas, converting each call's start
 * time to its own office's time zone (scripts/profile_data.py re-checks them), so they do not depend on the app's bucketing
 * code. Zero buckets are implied: any bucket not listed must be empty.
 */
@SpringBootTest
@AutoConfigureMockMvc
class LocalTimeBucketsTest {

    @Autowired MockMvc mvc;

    private static Map<String, Integer> expected(Object... keyThenCount) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < keyThenCount.length; i += 2) m.put((String) keyThenCount[i], (Integer) keyThenCount[i + 1]);
        return m;
    }

    private Map<String, Integer> buckets(String from, String to, String granularity) throws Exception {
        JsonNode d = new ObjectMapper().readTree(mvc.perform(get("/api/dashboard").param("from", from).param("to", to)
                .param("granularity", granularity)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        Map<String, Integer> m = new LinkedHashMap<>();
        for (JsonNode b : d.get("timeseries").get("buckets")) m.put(b.get("start").asText(), b.get("calls").asInt());
        return m;
    }

    private static Map<String, Integer> nonZero(Map<String, Integer> m) {
        Map<String, Integer> out = new LinkedHashMap<>();
        m.forEach((k, v) -> { if (v != 0) out.put(k, v); });
        return out;
    }

    @Test
    void lastSevenDaysByLocalDay() throws Exception {
        Map<String, Integer> expected = expected("2026-10-22", 1, "2026-10-23", 102, "2026-10-24", 68, "2026-10-25", 19, "2026-10-26", 80, "2026-10-27", 104, "2026-10-28", 96, "2026-10-29", 121);
        assertEquals(expected, nonZero(buckets("2026-10-23T02:22:51Z", "2026-10-30T02:22:52Z", "day")));
    }

    @Test
    void oneBusyDayByLocalHour() throws Exception {
        Map<String, Integer> expected = expected("2026-10-27T07:00:00", 1, "2026-10-27T08:00:00", 5, "2026-10-27T09:00:00", 8, "2026-10-27T10:00:00", 12, "2026-10-27T11:00:00", 12, "2026-10-27T12:00:00", 11, "2026-10-27T13:00:00", 14, "2026-10-27T14:00:00", 13, "2026-10-27T15:00:00", 6, "2026-10-27T16:00:00", 6, "2026-10-27T17:00:00", 7, "2026-10-27T18:00:00", 5, "2026-10-27T19:00:00", 4);
        Map<String, Integer> actual = new LinkedHashMap<>();
        buckets("2026-10-23T02:22:51Z", "2026-10-30T02:22:52Z", "hour").forEach((k, v) -> {
            if (k.startsWith("2026-10-27") && v != 0) actual.put(k, v);
        });
        assertEquals(expected, actual);
    }

    @Test
    void sixtyDaysByLocalDay() throws Exception {
        Map<String, Integer> expected = expected("2026-08-31", 5, "2026-09-01", 96, "2026-09-02", 116, "2026-09-03", 93, "2026-09-04", 109, "2026-09-05", 65, "2026-09-06", 16, "2026-09-07", 91, "2026-09-08", 91, "2026-09-09", 104, "2026-09-10", 113, "2026-09-11", 108, "2026-09-12", 58, "2026-09-13", 21, "2026-09-14", 92, "2026-09-15", 92, "2026-09-16", 118, "2026-09-17", 102, "2026-09-18", 95, "2026-09-19", 52, "2026-09-20", 27, "2026-09-21", 90, "2026-09-22", 108, "2026-09-23", 83, "2026-09-24", 84, "2026-09-25", 112, "2026-09-26", 57, "2026-09-27", 29, "2026-09-28", 113, "2026-09-29", 103, "2026-09-30", 82, "2026-10-01", 96, "2026-10-02", 108, "2026-10-03", 68, "2026-10-04", 19, "2026-10-05", 82, "2026-10-06", 85, "2026-10-07", 98, "2026-10-08", 132, "2026-10-09", 115, "2026-10-10", 51, "2026-10-11", 34, "2026-10-12", 112, "2026-10-13", 112, "2026-10-14", 90, "2026-10-15", 89, "2026-10-16", 104, "2026-10-17", 61, "2026-10-18", 20, "2026-10-19", 97, "2026-10-20", 102, "2026-10-21", 104, "2026-10-22", 106, "2026-10-23", 102, "2026-10-24", 68, "2026-10-25", 19, "2026-10-26", 80, "2026-10-27", 104, "2026-10-28", 96, "2026-10-29", 121);
        Map<String, Integer> actual = nonZero(buckets("2026-09-01T00:00:00Z", "2026-10-31T00:00:00Z", "day"));
        assertEquals(expected, actual);
        assertEquals(5000, actual.values().stream().mapToInt(i -> i).sum());
    }
}
