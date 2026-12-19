package com.invoca.insights.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Filter combinations against the real CSVs. The expected numbers were computed independently of the app: pandas on
 * data/calls.csv (latest version per call at the final clock instant, then the filters, then counts) and re-checked each
 * time by scripts/profile_data.py. Filters combine with AND across kinds and OR within one kind.
 */
@SpringBootTest
@AutoConfigureMockMvc
class FilterCombinationsTest {

    private static final List<String> OUTCOMES =
            List.of("booked", "qualified_lead", "not_qualified", "missed", "voicemail", "pending");

    /** One request and its expected result; outcome counts follow {@link #OUTCOMES} order. */
    private record Combo(String name, String[] params, int calls, int[] outcomes, String revenue) {}

    private static Combo combo(String name, String[] params, int calls, int[] outcomes, String revenue) {
        return new Combo(name, params, calls, outcomes, revenue);
    }

    private static final List<Combo> COMBOS = List.of(
        combo("channel paid_search", new String[] {"channel", "paid_search"}, 2344, new int[] {556, 513, 757, 317, 175, 26}, "197115.00"),
        combo("channels paid_search + organic", new String[] {"channel", "paid_search", "channel", "organic"}, 3077, new int[] {757, 672, 950, 440, 228, 30}, "274890.00"),
        combo("campaign cmp_01", new String[] {"campaign", "cmp_01"}, 634, new int[] {148, 131, 213, 86, 46, 10}, "50816.00"),
        combo("campaign unattributed", new String[] {"campaign", "unattributed"}, 144, new int[] {42, 31, 41, 23, 7, 0}, "15138.00"),
        combo("campaign cmp_01 + unattributed", new String[] {"campaign", "cmp_01", "campaign", "unattributed"}, 778, new int[] {190, 162, 254, 109, 53, 10}, "65954.00"),
        combo("outcome booked", new String[] {"outcome", "booked"}, 1204, new int[] {1204, 0, 0, 0, 0, 0}, "432894.00"),
        combo("outcome pending", new String[] {"outcome", "pending"}, 41, new int[] {0, 0, 0, 0, 0, 41}, "0.00"),
        combo("outcomes missed + voicemail", new String[] {"outcome", "missed", "outcome", "voicemail"}, 1055, new int[] {0, 0, 0, 686, 369, 0}, "0.00"),
        combo("range Oct 1-8", new String[] {"from", "2026-10-01T00:00:00Z", "to", "2026-10-08T00:00:00Z"}, 550, new int[] {129, 112, 191, 72, 45, 1}, "50157.00"),
        combo("channel paid_search + outcome booked", new String[] {"channel", "paid_search", "outcome", "booked"}, 556, new int[] {556, 0, 0, 0, 0, 0}, "197115.00"),
        combo("range + channel social + outcome qualified_lead", new String[] {"channel", "social", "from", "2026-10-01T00:00:00Z", "outcome", "qualified_lead", "to", "2026-10-08T00:00:00Z"}, 17, new int[] {0, 17, 0, 0, 0, 0}, "0.00"),
        combo("campaign cmp_04 + outcome pending", new String[] {"campaign", "cmp_04", "outcome", "pending"}, 3, new int[] {0, 0, 0, 0, 0, 3}, "0.00"),
        combo("EMPTY channel paid_search + campaign cmp_08", new String[] {"campaign", "cmp_08", "channel", "paid_search"}, 0, new int[] {0, 0, 0, 0, 0, 0}, "0.00")
    );

    @Autowired MockMvc mvc;

    @Test
    void everyFilterCombinationGivesTheIndependentlyComputedResult() throws Exception {
        for (Combo c : COMBOS) {
            MockHttpServletRequestBuilder req = get("/api/dashboard");
            for (int i = 0; i < c.params().length; i += 2) req.param(c.params()[i], c.params()[i + 1]);
            JsonNode d = new ObjectMapper().readTree(mvc.perform(req).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertEquals(c.calls(), d.get("kpis").get("calls").asInt(), c.name() + " calls");
            assertEquals(0, new BigDecimal(c.revenue()).compareTo(d.get("kpis").get("bookedRevenue").decimalValue()), c.name() + " revenue");
            for (int i = 0; i < OUTCOMES.size(); i++) {
                int sum = 0;
                for (JsonNode ch : d.get("channels")) sum += ch.get("outcomes").get(OUTCOMES.get(i)).asInt();
                assertEquals(c.outcomes()[i], sum, c.name() + " " + OUTCOMES.get(i));
            }
        }
    }

    @Test
    void theTableIncludesAnEmptyResult() {
        assertEquals(1, COMBOS.stream().filter(c -> c.calls() == 0).count());
    }
}
