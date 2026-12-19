package com.berthline.tatkal.application;

import com.berthline.shared.audit.AuditService;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import com.berthline.tatkal.TatkalApi;
import com.berthline.tatkal.domain.TatkalError;
import com.berthline.tatkal.infrastructure.TatkalPolicyStore;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TatkalService implements TatkalApi {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final TatkalPolicyStore store;
    private final AuditService audit;
    private final Clock clock;

    TatkalService(TatkalPolicyStore store, AuditService audit, Clock clock) {
        this.store = store;
        this.audit = audit;
        this.clock = clock;
    }

    /** Sleeper is the only non-AC class; every other class is in the AC group. */
    public static String classGroup(String travelClass) {
        return "SL".equals(travelClass) ? "NON_AC" : "AC";
    }

    @Override
    @Transactional(readOnly = true)
    public Policy policyFor(String travelClass) {
        return find(classGroup(travelClass));
    }

    @Override
    @Transactional(readOnly = true)
    public Instant opensAt(String travelClass, LocalDate originDate) {
        Policy policy = policyFor(travelClass);
        return originDate.minusDays(policy.opensDaysBefore()).atTime(policy.opensAt()).atZone(INDIA).toInstant();
    }

    @Transactional(readOnly = true)
    public List<Policy> all() {
        return store.all();
    }

    @Transactional
    public Policy update(Policy changed, int expectedVersion) {
        Policy before = find(changed.classGroup());
        if (!store.update(changed, expectedVersion, OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))) {
            throw new ApiException(CommonError.CONFLICT, "This policy was changed by someone else. Reload it and try again.");
        }
        Policy after = find(changed.classGroup());
        audit.record("TATKAL_POLICY_UPDATED", "TATKAL_POLICY", changed.classGroup(), before, after);
        return after;
    }

    private Policy find(String classGroup) {
        return store.find(classGroup)
                .orElseThrow(() -> new ApiException(TatkalError.POLICY_NOT_FOUND, "No Tatkal policy for " + classGroup + "."));
    }
}
