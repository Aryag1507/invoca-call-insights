package com.invoca.insights.load;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

/** The web server must not accept requests until every CSV row is loaded (no partial data served as 200). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "test.fresh-context=load-before-serve")
class LoadBeforeServeTest {

    static final AtomicInteger ROWS_WHEN_SERVER_STARTED = new AtomicInteger(-1);

    @TestConfiguration
    static class Probe {
        @Bean
        ServerStartProbe serverStartProbe(JdbcTemplate jdbc) {
            return new ServerStartProbe(jdbc);
        }
    }

    static class ServerStartProbe {
        private final JdbcTemplate jdbc;

        ServerStartProbe(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @EventListener
        void onServerStarted(WebServerInitializedEvent e) {
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM call_versions", Integer.class);
            ROWS_WHEN_SERVER_STARTED.set(n == null ? -2 : n);
        }
    }

    @Autowired JdbcTemplate jdbc;

    @Test
    void allRowsAndFlagsAreLoadedBeforeTheServerAcceptsRequests() {
        assertEquals(5411, ROWS_WHEN_SERVER_STARTED.get());
        assertEquals(5000, jdbc.queryForObject("SELECT COUNT(*) FROM call_versions WHERE is_first_version", Integer.class));
    }
}
