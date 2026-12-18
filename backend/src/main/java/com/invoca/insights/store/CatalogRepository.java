package com.invoca.insights.store;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CatalogRepository {

    public record Campaign(String id, String name, String channel, BigDecimal dailyBudgetUsd) {}

    public record Location(String id, String name, String timezone) {}

    private final JdbcTemplate jdbc;

    public CatalogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Campaign> campaigns() {
        return jdbc.query("SELECT campaign_id, name, channel, daily_budget_usd FROM campaigns ORDER BY campaign_id",
                (rs, i) -> new Campaign(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4)));
    }

    public List<Location> locations() {
        return jdbc.query("SELECT location_id, name, timezone FROM locations ORDER BY location_id",
                (rs, i) -> new Location(rs.getString(1), rs.getString(2), rs.getString(3)));
    }

    public List<String> channels() {
        return jdbc.queryForList("SELECT DISTINCT channel FROM campaigns ORDER BY channel", String.class);
    }
}
