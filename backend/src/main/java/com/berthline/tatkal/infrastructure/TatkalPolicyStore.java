package com.berthline.tatkal.infrastructure;

import com.berthline.tatkal.TatkalApi.Policy;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

@Component
public class TatkalPolicyStore {

    private static final RowMapper<Policy> POLICY = (rs, n) -> new Policy(rs.getString(1), rs.getInt(2),
            rs.getObject(3, LocalTime.class), rs.getInt(4), rs.getBoolean(5), rs.getBoolean(6), rs.getBoolean(7), rs.getInt(8));
    private static final String COLUMNS = """
            class_group, opens_days_before, opens_at_time, max_passengers, requires_verified_user,
            refund_on_confirmed_cancel, active, version""";

    private final JdbcTemplate jdbc;

    TatkalPolicyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Policy> all() {
        return jdbc.query("SELECT " + COLUMNS + " FROM tatkal_policy ORDER BY class_group", POLICY);
    }

    public Optional<Policy> find(String classGroup) {
        return jdbc.query("SELECT " + COLUMNS + " FROM tatkal_policy WHERE class_group = ?", POLICY, classGroup)
                .stream().findFirst();
    }

    /** Optimistic: updates only if the version still matches. Returns false otherwise. */
    public boolean update(Policy p, int expectedVersion, OffsetDateTime now) {
        return jdbc.update("""
                UPDATE tatkal_policy SET opens_days_before = ?, opens_at_time = ?, max_passengers = ?,
                    requires_verified_user = ?, refund_on_confirmed_cancel = ?, active = ?, version = version + 1, updated_at = ?
                WHERE class_group = ? AND version = ?""",
                p.opensDaysBefore(), p.opensAt(), p.maxPassengers(), p.requiresVerifiedUser(), p.refundOnConfirmedCancel(),
                p.active(), now, p.classGroup(), expectedVersion) == 1;
    }
}
