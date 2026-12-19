package com.berthline.railway.application;

import com.berthline.railway.application.DatameetImportPlanner.ImportPlan;
import com.berthline.railway.domain.RailwayError;
import com.berthline.railway.infrastructure.ImportJobStore;
import com.berthline.railway.infrastructure.ImportJobStore.ImportJob;
import com.berthline.railway.infrastructure.ImportWriter;
import com.berthline.railway.infrastructure.datameet.DatameetDataset;
import com.berthline.railway.infrastructure.datameet.DatameetReader;
import com.berthline.shared.audit.AuditService;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.web.PageResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Two steps, so an administrator sees what will happen before anything changes:
 * <ol>
 *   <li>validate: read the files, build the plan, store a report (nothing else is written);</li>
 *   <li>apply: re-read the same files, check they are unchanged, write everything in one transaction.</li>
 * </ol>
 */
@Service
public class ImportService {

    static final String SOURCE_NAME = "datameet/railways";
    private static final String SOURCE_URL = "https://github.com/datameet/railways";
    private static final String SOURCE_LICENSE = "CC0 1.0 Universal (public domain dedication)";
    private static final String SOURCE_NOTES = "Commit e0c538a1, August 2016. Gathered by Sanjay Bhangar and Sajjad Anwar. "
            + "Not current timetables. Per-stop distances are estimated and running days assumed daily by the importer.";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private static final Logger log = LoggerFactory.getLogger(ImportService.class);

    private final DatameetReader reader;
    private final ImportWriter writer;
    private final ImportJobStore jobs;
    private final AuditService audit;
    private final ImportProperties properties;
    private final TransactionTemplate transactions;
    private final Clock clock;

    ImportService(DatameetReader reader, ImportWriter writer, ImportJobStore jobs, AuditService audit,
            ImportProperties properties, TransactionTemplate transactions, Clock clock) {
        this.reader = reader;
        this.writer = writer;
        this.jobs = jobs;
        this.audit = audit;
        this.properties = properties;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** Dry run. {@code effectiveFrom} is when imported timetables take effect (default: today in India). */
    public ImportJob validate(LocalDate effectiveFrom) {
        OffsetDateTime started = now();
        LocalDate from = effectiveFrom != null ? effectiveFrom : LocalDate.now(clock.withZone(INDIA));
        Path folder = folder();
        DatameetDataset data = reader.read(folder);
        requireRecognised(data.sha256());
        ImportPlan plan = DatameetImportPlanner.plan(data);

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("dataset", SOURCE_NAME);
        stats.put("effectiveFrom", from.toString());
        stats.put("files", data.sha256());
        stats.put("counts", plan.counts());
        stats.put("rejectedByReason", plan.reasons());

        Long actor = currentActor();
        Long id = transactions.execute(tx -> {
            long sourceId = writer.upsertSource(SOURCE_NAME, SOURCE_URL, SOURCE_LICENSE, SOURCE_NOTES, started);
            return jobs.insert(sourceId, "VALIDATED", stats, plan.problems(), actor, started, now());
        });
        log.info("Validated datameet import {}: {}", id, plan.counts());
        return jobs.find(id).orElseThrow();
    }

    public ImportJob apply(long jobId) {
        ImportJob before = jobs.find(jobId).orElseThrow(ImportService::notFound);
        requireValidated(before);
        // Read and plan outside the transaction: it takes seconds and needs no locks.
        DatameetDataset data = reader.read(folder());
        if (!data.sha256().equals(fileChecksums(before.stats()))) {
            throw new ApiException(RailwayError.IMPORT_FILES_CHANGED,
                    "The dataset files changed after this import was validated. Validate again.");
        }
        ImportPlan plan = DatameetImportPlanner.plan(data);
        LocalDate effectiveFrom = LocalDate.parse(before.stats().get("effectiveFrom").asString());

        try {
            transactions.executeWithoutResult(tx -> {
                ImportJob job = jobs.findForUpdate(jobId).orElseThrow(ImportService::notFound);
                requireValidated(job); // re-checked under the lock: a second click waits here, then stops
                Map<String, Integer> applied = writer.apply(plan, job.sourceId(), effectiveFrom, now());
                Map<String, Object> stats = new LinkedHashMap<>();
                job.stats().properties().forEach(entry -> stats.put(entry.getKey(), entry.getValue()));
                stats.put("applied", applied);
                jobs.finish(jobId, "APPLIED", stats, now());
                audit.record("IMPORT_APPLIED", "IMPORT_JOB", jobId, null, applied);
            });
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Import {} failed; nothing was written", jobId, ex);
            transactions.executeWithoutResult(tx -> jobs.finish(jobId, "FAILED", before.stats(), now()));
            throw ex;
        }
        return jobs.find(jobId).orElseThrow();
    }

    public ImportJob get(long id) {
        return jobs.find(id).orElseThrow(ImportService::notFound);
    }

    public PageResponse<ImportJob> list(int page, int size) {
        return jobs.list(page, size);
    }

    private Path folder() {
        Path folder = properties.datameetPath();
        if (!reader.filesPresent(folder)) {
            throw new ApiException(RailwayError.IMPORT_FILES_MISSING,
                    "The dataset files are not in " + folder + ". Run data\\fetch-datameet.ps1 first.");
        }
        return folder;
    }

    private void requireRecognised(Map<String, String> sha256) {
        if (properties.verifyChecksums() && !sha256.equals(DatameetReader.PINNED)) {
            throw new ApiException(RailwayError.DATASET_NOT_RECOGNISED,
                    "These files are not the dataset version the importer was checked against (commit e0c538a1). "
                            + "Download them again with data\\fetch-datameet.ps1.");
        }
    }

    private static void requireValidated(ImportJob job) {
        if (!"VALIDATED".equals(job.status())) {
            throw new ApiException(RailwayError.IMPORT_NOT_APPLICABLE,
                    "This import is " + job.status().toLowerCase() + "; only a validated import can be applied.");
        }
    }

    private static Map<String, String> fileChecksums(JsonNode stats) {
        Map<String, String> sums = new LinkedHashMap<>();
        stats.get("files").properties().forEach(entry -> sums.put(entry.getKey(), entry.getValue().asString()));
        return sums;
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static Long currentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof Jwt jwt ? Long.valueOf(jwt.getSubject()) : null;
    }

    private static ApiException notFound() {
        return new ApiException(RailwayError.IMPORT_NOT_FOUND, "No import with this id.");
    }
}
