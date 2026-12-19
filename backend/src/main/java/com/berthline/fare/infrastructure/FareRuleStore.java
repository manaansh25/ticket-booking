package com.berthline.fare.infrastructure;

import com.berthline.fare.domain.FareRules;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Loads rule sets with all their rates. */
@Component
public class FareRuleStore {

    public record RuleSetSummary(long id, String name, String status, LocalDate effectiveFrom, LocalDate effectiveTo) {
    }

    private final JdbcTemplate jdbc;

    FareRuleStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The ACTIVE rule set covering {@code date}; the database allows at most one. */
    public Optional<FareRules> activeOn(LocalDate date) {
        return jdbc.queryForList("""
                SELECT id FROM fare_rule_set WHERE status = 'ACTIVE'
                  AND effective_from <= ? AND (effective_to IS NULL OR effective_to >= ?)""",
                Long.class, date, date).stream().findFirst().flatMap(this::load);
    }

    public List<RuleSetSummary> list() {
        return jdbc.query("SELECT id, name, status, effective_from, effective_to FROM fare_rule_set ORDER BY effective_from DESC, id DESC",
                (rs, n) -> new RuleSetSummary(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class)));
    }

    public Optional<FareRules> load(long id) {
        List<FareRules> found = jdbc.query("""
                SELECT id, name, effective_from, effective_to, child_age_from, child_age_to, child_base_pct, notes
                FROM fare_rule_set WHERE id = ?""",
                (rs, n) -> new FareRules(rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getObject(4, LocalDate.class), rs.getInt(5), rs.getInt(6), rs.getBigDecimal(7), rs.getString(8),
                        new LinkedHashMap<>()),
                id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        FareRules base = found.getFirst();

        Map<String, List<FareRules.Slab>> slabs = new HashMap<>();
        jdbc.query("SELECT travel_class, from_km, to_km, rate_per_km FROM fare_distance_slab WHERE rule_set_id = ? ORDER BY travel_class, from_km",
                rs -> {
                    slabs.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                            .add(new FareRules.Slab(rs.getInt(2), rs.getInt(3), rs.getBigDecimal(4)));
                }, id);
        Map<String, FareRules.Tatkal> tatkal = new HashMap<>();
        jdbc.query("SELECT travel_class, pct_of_base, min_charge, max_charge FROM tatkal_fare_rule WHERE rule_set_id = ?",
                rs -> {
                    tatkal.put(rs.getString(1), new FareRules.Tatkal(rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4)));
                }, id);
        Map<String, FareRules.ClassRate> classes = new LinkedHashMap<>();
        jdbc.query("""
                SELECT r.travel_class, r.min_chargeable_km, r.reservation_charge, r.superfast_charge, r.gst_pct
                FROM fare_class_rate r JOIN travel_class c ON c.code = r.travel_class
                WHERE r.rule_set_id = ? ORDER BY c.sort_order""",
                rs -> {
                    String code = rs.getString(1);
                    BigDecimal reservation = rs.getBigDecimal(3);
                    classes.put(code, new FareRules.ClassRate(code, rs.getInt(2), reservation, rs.getBigDecimal(4),
                            rs.getBigDecimal(5), List.copyOf(slabs.getOrDefault(code, List.of())), tatkal.get(code)));
                }, id);
        return Optional.of(new FareRules(base.id(), base.name(), base.effectiveFrom(), base.effectiveTo(),
                base.childAgeFrom(), base.childAgeTo(), base.childBasePct(), base.notes(), classes));
    }
}
