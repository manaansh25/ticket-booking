package com.berthline.inventory.application;

import com.berthline.inventory.domain.InventoryError;
import com.berthline.inventory.infrastructure.RunStore;
import com.berthline.inventory.infrastructure.RunStore.RunRow;
import com.berthline.shared.audit.AuditService;
import com.berthline.shared.error.ApiException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps train runs generated for the booking window. Runs are created once and never rewritten. */
@Service
@EnableConfigurationProperties(InventoryProperties.class)
public class RunAdminService {

    public record GenerateResult(LocalDate from, LocalDate to, int created) {
    }

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Logger log = LoggerFactory.getLogger(RunAdminService.class);

    private final RunStore runs;
    private final AuditService audit;
    private final InventoryProperties properties;
    private final Clock clock;

    RunAdminService(RunStore runs, AuditService audit, InventoryProperties properties, Clock clock) {
        this.runs = runs;
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
    }

    /** The default window: from {@code runDaysBehind} days ago to {@code runDaysAhead} days ahead. */
    @Transactional
    public GenerateResult generate(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(clock.withZone(INDIA));
        LocalDate start = from != null ? from : today.minusDays(properties.runDaysBehind());
        LocalDate end = to != null ? to : today.plusDays(properties.runDaysAhead());
        if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) > 400) {
            throw new ApiException(InventoryError.INVALID_RANGE, "Choose an end date on or after the start, at most 400 days later.");
        }
        int created = runs.generate(start, end, properties.bookingOpensDaysBefore(),
                OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        GenerateResult result = new GenerateResult(start, end, created);
        audit.record("RUNS_GENERATED", "TRAIN_RUN_BATCH", start + ".." + end, null, Map.of("created", created));
        log.info("Generated {} train runs for {}..{}", created, start, end);
        return result;
    }

    /** Daily at 02:00 India time. Safe to repeat: existing runs are left alone. */
    @Scheduled(cron = "0 0 2 * * *", zone = "Asia/Kolkata")
    void generateDaily() {
        generate(null, null);
    }

    @Transactional(readOnly = true)
    public List<RunRow> list(String trainNumber, LocalDate originDate) {
        return runs.list(trainNumber, originDate, 200);
    }
}
