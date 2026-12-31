package com.hethongdata.taichinh.service.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.application.port.model.ExternalOperation;
import com.hethongdata.taichinh.common.AppParams;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.CreateIngestionJobRequest;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.IngestionExecutionResponse;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.IngestionJobResponse;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.UpdateIngestionJobActivationRequest;
import com.hethongdata.taichinh.entity.ingestion.IngestionJobEntity;
import com.hethongdata.taichinh.entity.ingestion.IngestionRunEntity;
import com.hethongdata.taichinh.repository.jpa.ingestion.IngestionRunJpaRepository;
import com.hethongdata.taichinh.service.news.NewsWorkflowService;
import com.hethongdata.taichinh.service.financial.FinancialStatementBuildService;
import com.hethongdata.taichinh.service.macro.MacroWorkflowService;
import com.hethongdata.taichinh.service.financial.FinancialMetricWorkflowService;
import com.hethongdata.taichinh.service.market.MarketIndexWorkflowService;
import com.hethongdata.taichinh.service.market.MarketPriceWorkflowService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Arrays;
import java.util.stream.Collectors;
import java.util.UUID;

@Service
public class IngestionJobService {

    private static final Logger LOGGER = LoggerFactory.getLogger(IngestionJobService.class);
    @org.springframework.beans.factory.annotation.Autowired private com.hethongdata.taichinh.service.admin.NativeJobGuard jobGuard;

    private final IngestionJobPersistenceService ingestionJobs;
    private final IngestionRunJpaRepository ingestionRuns;
    private final IngestionService ingestionService;
    private final RetryBudgetService retryBudgetService;
    private final NewsWorkflowService newsWorkflowService;
    private final FinancialStatementBuildService financialStatementBuildService;
    private final MacroWorkflowService macroWorkflowService;
    private final FinancialMetricWorkflowService financialMetricWorkflowService;
    private final MarketPriceWorkflowService marketPriceWorkflowService;
    private final MarketIndexWorkflowService marketIndexWorkflowService;
    private final com.hethongdata.taichinh.service.market.SupplementaryDataWorkflowService supplementaryWorkflow;

    @org.springframework.beans.factory.annotation.Autowired private com.hethongdata.taichinh.service.admin.AdminChangeLog changes;

    @org.springframework.beans.factory.annotation.Autowired private com.hethongdata.taichinh.repository.jpa.master.SecurityJpaRepository securities;

    private java.time.Clock clock = java.time.Clock.systemUTC();

    @Value("${financial.ingestion.scheduler.allowed-job-codes:}")
    private String scheduledJobCodes = "";

    public IngestionJobService(
            IngestionJobPersistenceService ingestionJobs,
            IngestionRunJpaRepository ingestionRuns,
            IngestionService ingestionService,
            RetryBudgetService retryBudgetService,
            NewsWorkflowService newsWorkflowService,
            FinancialStatementBuildService financialStatementBuildService,
            MacroWorkflowService macroWorkflowService,
            FinancialMetricWorkflowService financialMetricWorkflowService,
            MarketPriceWorkflowService marketPriceWorkflowService,
            MarketIndexWorkflowService marketIndexWorkflowService,
            com.hethongdata.taichinh.service.market.SupplementaryDataWorkflowService supplementaryWorkflow) {
        this.ingestionJobs = ingestionJobs;
        this.ingestionRuns = ingestionRuns;
        this.ingestionService = ingestionService;
        this.retryBudgetService = retryBudgetService;
        this.newsWorkflowService = newsWorkflowService;
        this.financialStatementBuildService = financialStatementBuildService;
        this.macroWorkflowService = macroWorkflowService;
        this.financialMetricWorkflowService = financialMetricWorkflowService;
        this.marketPriceWorkflowService = marketPriceWorkflowService;
        this.marketIndexWorkflowService = marketIndexWorkflowService;
        this.supplementaryWorkflow = supplementaryWorkflow;
    }

    @Transactional
    public IngestionJobResponse create(CreateIngestionJobRequest request) {
        validateCron(request.cronExpression());
        String datasetType = AppParams.requiredUpper(request.datasetType(), "datasetType");
        validateDatasetType(datasetType);
        if (request.parameters() == null || !request.parameters().isObject()) {
            throw new IllegalArgumentException("parameters must be a JSON object");
        }
        validateScope(request.parameters());
        short maxRetries =
                request.maxRetries() == null
                        ? AppParams.DEFAULT_MAX_RETRIES
                        : request.maxRetries();
        if (maxRetries != AppParams.DEFAULT_MAX_RETRIES) {
            throw new IllegalArgumentException(
                    "maxRetries must be "
                            + AppParams.DEFAULT_MAX_RETRIES
                            + " for this retry policy");
        }
        int timeoutSeconds =
                request.timeoutSeconds() == null
                        ? AppParams.DEFAULT_INGESTION_TIMEOUT_SECONDS
                        : request.timeoutSeconds();
        if (maxRetries < 0 || timeoutSeconds <= 0) {
            throw new IllegalArgumentException(
                    "maxRetries must be non-negative and timeoutSeconds must be positive");
        }
        IngestionJobEntity entity =
                ingestionJobs.create(
                        AppParams.requiredUpper(request.dataSourceCode(), "dataSourceCode"),
                        AppParams.requiredUpper(request.code(), "code"),
                        AppParams.requiredTrimmed(request.name(), "name"),
                        datasetType,
                        request.cronExpression(),
                        request.parameters(),
                        maxRetries,
                        timeoutSeconds,
                        request.active() == null || request.active());
        LOGGER.info(
                "Created new ingestion job: code={}, dataSource={}, datasetType={}, cron={}",
                entity.getCode(),
                entity.getDataSource().getCode(),
                datasetType,
                entity.getCronExpression());
        return recordChange("Ingestion job created", null, IngestionJobResponse.from(entity));
    }

    private IngestionJobResponse recordChange(String reason, IngestionJobResponse before, IngestionJobResponse after) {
        changes.record("JOB_CONFIG", "job:" + after.id(), reason, before, after);
        return after;
    }

    public IngestionExecutionResponse runNow(UUID jobId) {
        IngestionJobEntity job =
                ingestionJobs
                        .findEntityById(jobId)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Ingestion job not found: " + jobId));
        if (!job.isActive()) {
            throw new IllegalArgumentException("Ingestion job is inactive: " + jobId);
        }
        requireActiveSource(job);
        LOGGER.info("Executing ingestion job manually: id={}, code={}", job.getId(), job.getCode());
        return executeWithBudget(job, "MANUAL");
    }

    public List<IngestionJobResponse> listActive() {
        return ingestionJobs.findActiveEntities().stream().map(IngestionJobResponse::from).toList();
    }

    public List<IngestionJobResponse> listAll() {
        return ingestionJobs.findAllEntities().stream().map(IngestionJobResponse::from).toList();
    }

    /** A one-off execution never enables the cron schedule. Uses the same dispatcher/retry policy. */
    public IngestionExecutionResponse runOnce(UUID jobId) {
        IngestionJobEntity job = ingestionJobs.findEntityById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Ingestion job not found: " + jobId));
        requireActiveSource(job);
        return executeWithBudget(job, "MANUAL");
    }

    public IngestionExecutionResponse runPriceVersion(UUID jobId, UUID versionId) {
        return runVersion(jobId,versionId);
    }

    public IngestionExecutionResponse runVersion(UUID jobId, UUID versionId) {
        return underGuard(jobId, () -> runVersionUnlocked(jobId, versionId));
    }
    private IngestionExecutionResponse runVersionUnlocked(UUID jobId, UUID versionId) {
        var job=ingestionJobs.findEntityById(jobId).orElseThrow(() -> new IllegalArgumentException("Job not found"));
        requireActiveSource(job);
        String code=job.getCode();
        if(marketPriceWorkflowService.supports(code)) return marketPriceWorkflowService.executeVersion(job,versionId,"MANUAL");
        if(financialStatementBuildService.supports(code)) return financialStatementBuildService.executeVersion(job,versionId,"MANUAL");
        if(financialMetricWorkflowService.supports(code)) return financialMetricWorkflowService.executeVersion(job,versionId,"MANUAL");
        if(marketIndexWorkflowService.supports(code)) return marketIndexWorkflowService.executeVersion(job,versionId,"MANUAL");
        if(supplementaryWorkflow.supports(code)) return supplementaryWorkflow.executeVersion(job,versionId,"MANUAL");
        throw new IllegalArgumentException("This job has no selected-version builder; use its reviewed native workflow");
    }

    @Transactional
    public IngestionJobResponse update(UUID jobId, CreateIngestionJobRequest request) {
        IngestionJobEntity job = ingestionJobs.findEntityById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Ingestion job not found: " + jobId));
        if (!job.getCode().equals(AppParams.requiredUpper(request.code(), "code"))) {
            throw new IllegalArgumentException("Job code is immutable; create a new job for a new identity");
        }
        validateCron(request.cronExpression());
        String domain = AppParams.requiredUpper(request.datasetType(), "datasetType");
        validateDatasetType(domain);
        if (request.parameters() == null || !request.parameters().isObject())
            throw new IllegalArgumentException("parameters must be a JSON object");
        validateScope(request.parameters());
        if (request.maxRetries() != null && request.maxRetries() != AppParams.DEFAULT_MAX_RETRIES)
            throw new IllegalArgumentException("maxRetries must be 10");
        int timeout = request.timeoutSeconds() == null ? job.getTimeoutSeconds() : request.timeoutSeconds();
        if (timeout < 1) throw new IllegalArgumentException("timeoutSeconds must be positive");
        var before = IngestionJobResponse.from(job);
        return recordChange("Ingestion job updated", before, IngestionJobResponse.from(ingestionJobs.upsert(
                AppParams.requiredUpper(request.dataSourceCode(), "dataSourceCode"), job.getCode(),
                AppParams.requiredTrimmed(request.name(), "name"), domain, request.cronExpression(),
                request.parameters(), AppParams.DEFAULT_MAX_RETRIES, timeout,
                request.active() == null ? job.isActive() : request.active())));
    }

    @Transactional
    public IngestionJobResponse setActive(UUID jobId, UpdateIngestionJobActivationRequest request) {
        var before = ingestionJobs.findEntityById(jobId).map(IngestionJobResponse::from).orElse(null);
        IngestionJobEntity job = ingestionJobs.setActive(jobId, request.active());
        LOGGER.info("Updated ingestion job activation: id={}, code={}, active={}", jobId, job.getCode(), request.active());
        if (request.active()) {
            retryBudgetService.resetAfterSuccess(job);
        }
        return recordChange("Ingestion job activation changed", before, IngestionJobResponse.from(job));
    }

    /** Polls active jobs; cron evaluation uses the last recorded run in UTC. */
    public void executeDueJobs() {
        var allowedCodes = Arrays.stream(scheduledJobCodes.split(","))
                .map(String::trim).filter(value -> !value.isEmpty())
                .map(value -> value.toUpperCase(java.util.Locale.ROOT))
                .collect(Collectors.toSet());
        executeDueJobs(code -> !MacroWorkflowService.JOBS.contains(code)
                && (allowedCodes.isEmpty() || allowedCodes.contains(code)));
    }

    public void executeDueMacroJobs() {
        executeDueJobs(MacroWorkflowService.JOBS::contains);
    }
    private void executeDueJobs(java.util.function.Predicate<String> acceptsCode) {
        Instant now = clock.instant();
        List<IngestionJobEntity> activeJobs = ingestionJobs.findActiveEntities();
        int dueCount = 0;
        for (IngestionJobEntity job : activeJobs) {

            if (!acceptsCode.test(job.getCode().toUpperCase(java.util.Locale.ROOT))) {
                continue;
            }

            if (!isDue(job, now)) {
                continue;
            }
            dueCount++;
            try {
                underGuard(job.getId(), () -> executeIfStillDue(job.getId()));
            } catch (RuntimeException exception) {
                LOGGER.warn(
                        "Scheduled ingestion job {} failed: {}",
                        job.getCode(),
                        exception.getMessage());
            }
        }
        if (dueCount > 0) {
            LOGGER.info("Scheduled ingestion sweep completed: executed {} due jobs out of {} active", dueCount, activeJobs.size());
        }
    }

    /**
     * One invocation makes one transport call. Failure is budgeted across later scheduled/manual
     * invocations.
     */
    private IngestionExecutionResponse executeWithBudget(
            IngestionJobEntity job, String triggerType) {
        return underGuard(job.getId(), () -> executeWithBudgetUnlocked(job, triggerType));
    }

    private IngestionExecutionResponse underGuard(
            UUID jobId, java.util.function.Supplier<IngestionExecutionResponse> work) {
        return jobGuard == null ? work.get() : jobGuard.run(jobId, work);
    }

    /** Another tick or instance may have finished this period while the caller waited for its turn. */
    private IngestionExecutionResponse executeIfStillDue(UUID jobId) {
        IngestionJobEntity job = ingestionJobs.findEntityById(jobId).orElse(null);
        if (job == null || !job.isActive() || !isDue(job, clock.instant())) {
            LOGGER.info("Skipped scheduled job {}: no longer due or disabled", jobId);
            return null;
        }
        if (!job.getDataSource().isActive()) {
            LOGGER.info("Skipped scheduled job {}: data source {} is inactive",
                    job.getCode(), job.getDataSource().getCode());
            return null;
        }
        LOGGER.info("Executing due scheduled job: code={}, cron={}", job.getCode(), job.getCronExpression());
        return executeWithBudgetUnlocked(job, "SCHEDULED");
    }

    private void requireActiveSource(IngestionJobEntity job) {
        if (!job.getDataSource().isActive()) throw new IllegalArgumentException("Data source is inactive");
    }

    private IngestionExecutionResponse executeWithBudgetUnlocked(IngestionJobEntity job,String triggerType) {
        try {
            IngestionExecutionResponse response = dispatch(job, triggerType);
            retryBudgetService.resetAfterSuccess(job);
            return response;
        } catch (IngestionExecutionException exception) {
            Long remaining = retryBudgetService.consumeFailedAttempt(job);
            if (remaining != null && remaining <= 0) {
                ingestionJobs.disableAfterRetryBudgetExhausted(job.getId());
                LOGGER.warn(
                        "Disabled ingestion job {} after exhausting its Redis retry budget",
                        job.getCode());
            }
            throw exception;
        }
    }

    private IngestionExecutionResponse dispatch(IngestionJobEntity job, String trigger) {
        String code = job.getCode();
        if (supplementaryWorkflow.supports(code)) return supplementaryWorkflow.execute(job, trigger);
        if (macroWorkflowService.supports(code)) return macroWorkflowService.execute(job, trigger);
        if (newsWorkflowService.supports(code)) return newsWorkflowService.execute(job, trigger);
        if (marketPriceWorkflowService.supports(code)) return marketPriceWorkflowService.execute(job, trigger);
        if (marketIndexWorkflowService.supports(code)) return marketIndexWorkflowService.execute(job, trigger);
        if (financialStatementBuildService.supports(code)) return financialStatementBuildService.execute(job, trigger);
        if (financialMetricWorkflowService.supports(code)) return financialMetricWorkflowService.execute(job, trigger);
        if (financialMetricWorkflowService.supportsCalculate(code)) return financialMetricWorkflowService.executeCalculate(job, trigger);
        return ingestionService.ingestJob(job, trigger);
    }

    private boolean isDue(IngestionJobEntity job, Instant now) {
        if (job.getCronExpression() == null || job.getCronExpression().isBlank()) {
            return false;
        }
        CronExpression cron = CronExpression.parse(job.getCronExpression());
        Optional<IngestionRunEntity> latest =
                ingestionRuns.findTopByIngestionJobIdOrderByStartedAtDesc(job.getId());
        Instant reference = latest.map(IngestionRunEntity::getStartedAt).orElse(job.getCreatedAt());
        // A job that was just enabled or rescheduled waits for its next period instead of catching up.
        if (job.getUpdatedAt().isAfter(reference)) reference = job.getUpdatedAt();
        Instant next = cron.next(reference.atZone(ZoneOffset.UTC)).toInstant();
        return !next.isAfter(now);
    }

    /** Rejects a scope that could only fail later on every scheduled run. */
    private void validateScope(JsonNode parameters) {
        String operation = parameters.path("operation").asText("").trim().toUpperCase(java.util.Locale.ROOT);
        if (!operation.isEmpty() && Arrays.stream(ExternalOperation.values()).noneMatch(value -> value.name().equals(operation)))
            throw new IllegalArgumentException("Unsupported job operation: " + operation);
        String symbol = parameters.path("symbol").asText("").trim();
        if (symbol.isEmpty() || operation.startsWith("INDEX_")) return;
        String securityId = parameters.path("securityId").asText("");
        var listings = securities.findAllBySymbolIgnoreCase(symbol);
        if (listings.isEmpty()) throw new IllegalArgumentException("Unknown security symbol: " + symbol);
        if (listings.stream().anyMatch(listing -> listing.getId().toString().equals(securityId))) return;
        String exchange = parameters.path("exchange").asText("").trim();
        if (securities.findListing(symbol, exchange).isEmpty())
            throw new IllegalArgumentException("Security " + symbol + " is not listed on " + exchange);
    }

    private void validateCron(String cronExpression) {
        if (cronExpression == null || cronExpression.isBlank()) {
            return;
        }
        if (!CronExpression.isValidExpression(cronExpression)) {
            throw new IllegalArgumentException("cronExpression is invalid");
        }
    }

    private void validateDatasetType(String datasetType) {
        if (!AppParams.INGESTION_DATASET_TYPES.contains(datasetType)) {
            throw new IllegalArgumentException("Unsupported datasetType: " + datasetType);
        }
    }
}
