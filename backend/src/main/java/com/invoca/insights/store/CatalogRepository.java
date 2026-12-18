package com.invoca.insights.store;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads the small reference tables: campaigns (with daily budgets) and office locations (with IANA time zones). */
@Repository
public class CatalogRepository {

    /** A marketing campaign. {@code dailyBudgetUsd} is a budget cap, not actual spend. */
    public record Campaign(String id, String name, String channel, BigDecimal dailyBudgetUsd) {}

    /** A call-handling office. {@code timezone} is an IANA zone id used for local-time bucketing. */
    public record Location(String id, String name, String timezone) {}

    private final JdbcTemplate jdbc;

    /** Wired by Spring. */
    public CatalogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** All campaigns, ordered by id. */
    public List<Campaign> campaigns() {
        return jdbc.query("SELECT campaign_id, name, channel, daily_budget_usd FROM campaigns ORDER BY campaign_id",
                (rs, i) -> new Campaign(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4)));
    }

    /** All office locations, ordered by id. */
    public List<Location> locations() {
        return jdbc.query("SELECT location_id, name, timezone FROM locations ORDER BY location_id",
                (rs, i) -> new Location(rs.getString(1), rs.getString(2), rs.getString(3)));
    }

    /** The distinct marketing channels, alphabetically. Derived from campaigns because every call has a channel. */
    public List<String> channels() {
        return jdbc.queryForList("SELECT DISTINCT channel FROM campaigns ORDER BY channel", String.class);
    }
}
