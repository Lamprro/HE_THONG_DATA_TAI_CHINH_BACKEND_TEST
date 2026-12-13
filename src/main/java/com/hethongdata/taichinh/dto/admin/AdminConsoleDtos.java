package com.hethongdata.taichinh.dto.admin;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.entity.admin.AdminCommandEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.entity.validation.ValidationRuleEntity;
import com.hethongdata.taichinh.entity.validation.ValidationResultEntity;

public final class AdminConsoleDtos {
    private AdminConsoleDtos() {}

    // Dataset primary keys may be numeric or UUID.
    public record DatasetFilters(
            String id, UUID rawPayloadId, UUID dataVersionId, String validationTarget,
            UUID llmRunId, Boolean isCanonical, Boolean isCurrent, Boolean isActive,
            String action, UUID ingestionJobId, UUID securityId, Long dataSourceId,
            UUID parentCommandId, String runId, String requestId, String symbol,
            UUID sourceRawPayloadId, String reportScope, String revisionStatus, String dataDomain,
            String ruleCode, String severity, String handlingStatus, String resultStatus,
            String intervalCode, UUID ingestionRunId) {}

    public record RuntimeStatus(String database, Map<String, SchedulerStatus> schedulers, String timezone,
            WorkerStatus adminWorkers) {}

    public record SchedulerStatus(boolean enabled, long intervalMs) {}
    public record SchedulerUpdate(@jakarta.validation.constraints.NotNull Boolean enabled) {}

    public record WorkerStatus(boolean commandsEnabled) {}

    public record CommandRequest(UUID idempotencyKey, String action, String reason, JsonNode input) {}

    public record CommandResponse(UUID id,
            @JsonProperty("idempotency_key") UUID idempotencyKey,
            String action, @JsonProperty("resource_key") String resourceKey,
            String reason, String principal, String status,
            @JsonProperty("request_json") JsonNode requestJson,
            @JsonProperty("result_json") JsonNode resultJson,
            @JsonProperty("progress_json") JsonNode progressJson,
            @JsonProperty("parent_command_id") UUID parentCommandId,
            @JsonProperty("error_message") String errorMessage,
            @JsonProperty("created_at") Instant createdAt,
            @JsonProperty("started_at") Instant startedAt,
            @JsonProperty("finished_at") Instant finishedAt,
            @JsonProperty("acknowledgement_note") String acknowledgementNote) {
        public static CommandResponse from(AdminCommandEntity row, ObjectMapper json) {
            return new CommandResponse(
                    row.getId(), row.getIdempotencyKey(), row.getAction(), row.getResourceKey(),
                    row.getReason(), row.getPrincipal(), row.getStatus(),
                    AdminJson.safe(json, row.getRequestJson()), AdminJson.safe(json, row.getResultJson()),
                    AdminJson.safe(json, row.getProgressJson()), row.getParentCommandId(), row.getErrorMessage(),
                    row.getCreatedAt(), row.getStartedAt(), row.getFinishedAt(), row.getAcknowledgementNote());
        }
    }

    public record HistoryPage<T>(List<T> content, long totalElements) {
        public static <T> HistoryPage<T> from(Page<T> records) {
            return new HistoryPage<>(records.getContent(), records.getTotalElements());
        }

        public static PageRequest request(int page, int size, String search) {
            if (page < 0 || page > 100000 || size < 1 || size > 500)
                throw new IllegalArgumentException("Invalid history page or size");
            if (search.length() > 100)
                throw new IllegalArgumentException("Search is limited to 100 characters");
            return PageRequest.of(page, size);
        }
    }

    public record LlmRunSummary(UUID id, String taskCode, String status, String symbol, UUID newsArticleId,
            String articleTitle, String provider, String modelName, String promptVersion, Integer httpStatus,
            int attemptCount, String errorMessage, Instant createdAt, Instant finishedAt, boolean retryable) {}

    public interface AiHistoryRow {
        UUID getId();
        String getAction();
        String getResourceKey();
        String getStatus();
        String getOutcome();
        String getErrorMessage();
        Instant getCreatedAt();
    }

    public record AiCommandSummary(UUID id, String action, String resourceKey, String status,
            String outcome, String errorMessage, Instant createdAt) {
        public static AiCommandSummary from(AiHistoryRow row) {
            return new AiCommandSummary(row.getId(), row.getAction(),
                    row.getResourceKey(), row.getStatus(), row.getOutcome(), row.getErrorMessage(), row.getCreatedAt());
        }
    }

    public record ReasonRequest(String reason) {}

    public record RetryRequest(UUID idempotencyKey, String reason, boolean reviewed) {}

    public record Summary(List<JobCount> jobs, List<StatusCount> commands, List<StatusCount> runs,
            List<VersionCount> versions, List<ValidationCount> validation) {}

    private static long longValue(Object value) {
        return ((Number) value).longValue();
    }

    public record JobCount(@JsonProperty("is_active") Boolean active, long count) {
        public static JobCount from(Object[] row) {
            return new JobCount((Boolean) row[0], longValue(row[1]));
        }
    }

    public record StatusCount(String status, long count) {
        public static StatusCount from(Object[] row) {
            return new StatusCount((String) row[0], longValue(row[1]));
        }
    }

    public record VersionCount(@JsonProperty("data_domain") String dataDomain, String status, long count) {
        public static VersionCount from(Object[] row) {
            return new VersionCount((String) row[0], (String) row[1], longValue(row[2]));
        }
    }

    public record ValidationCount(@JsonProperty("validation_target") String validationTarget,
            @JsonProperty("result_status") String resultStatus, long count) {
        public static ValidationCount from(Object[] row) {
            return new ValidationCount((String) row[0], (String) row[1], longValue(row[2]));
        }
    }

    public record IssueReview(UUID id, @JsonProperty("event_type") String eventType, String reason,
            String principal, @JsonProperty("created_at") Instant createdAt) {
        public static IssueReview from(ValidationResultEntity result, String principal) {
            return new IssueReview(result.getId(), "ISSUE_REVIEWED", result.getResolutionNote(), principal, result.getResolvedAt());
        }
    }

    public record ReviewReceipt(UUID id, UUID validationResultId, boolean validationStatusChanged) {}

    public record NewsCandidate(UUID articleId, String title, @JsonProperty("published_at") Instant publishedAt) {
        public static NewsCandidate from(Object[] row) {
            return new NewsCandidate((UUID) row[0], (String) row[1],
        row[2] == null ? null : java.time.Instant.EPOCH.plus(longValue(row[2]), java.time.temporal.ChronoUnit.MICROS));
        }
    }

    public record StorageOutcome(
            String outputTable,
            UUID versionId,
            String versionCode,
            String versionStatus,
            long versionWrittenCount,
            long fetchedCount,
            long insertedCount,
            long updatedCount,
            Long skippedCount,
            String skipReason,
            String symbol,
            List<JsonNode> writtenPreview,
            long existingCount,
            List<JsonNode> existingPreview,
            Map<String, String> existingExactFilters) {}

    public record RunInspection(
            JsonNode clickedRun,
            JsonNode sourceRun,
            List<JsonNode> buildRuns,
            List<JsonNode> rawPayloads,
            List<JsonNode> validationResults,
            List<JsonNode> versions,
            StorageOutcome storageOutcome) {}

    public interface CommandRow {
        UUID getId();
        String getAction();
        String getStatus();
        Instant getCreatedAt();
        String getReason();
        String getPrincipal();
        Instant getStartedAt();
    }

    public record CommandSummary(
            UUID id, String action, String status,
            @JsonProperty("created_at") Instant createdAt, String reason, String principal,
            @JsonProperty("started_at") Instant startedAt) {
        public static CommandSummary from(CommandRow row) {
            return new CommandSummary(
                    row.getId(), row.getAction(), row.getStatus(),
                    row.getCreatedAt(), AdminJson.cleanText(row.getReason()), row.getPrincipal(),
                    row.getStartedAt());
        }
    }

    public interface RunRow {
        UUID getId();
        UUID getIngestionJobId();
        Long getDataSourceId();
        String getSourceCode();
        String getStatus();
        Instant getStartedAt();
        Integer getFetchedCount();
        Integer getInsertedCount();
        Integer getUpdatedCount();
        Long getSkippedCount();
        Integer getErrorCount();
        String getSymbol();
    }

    public record RunSummary(
            UUID id, UUID ingestionJobId, Long dataSourceId,
            String sourceCode, String status, Instant startedAt,
            Integer fetchedCount, Integer insertedCount, Integer updatedCount,
            Long skippedCount, Integer errorCount, String symbol) {
        public static RunSummary from(RunRow row) {
            return new RunSummary(
                    row.getId(), row.getIngestionJobId(), row.getDataSourceId(),
                    row.getSourceCode(), row.getStatus(), row.getStartedAt(),
                    row.getFetchedCount(), row.getInsertedCount(), row.getUpdatedCount(),
                    row.getSkippedCount(), row.getErrorCount(), row.getSymbol());
        }
    }

    public interface ResultRow {
        UUID getId();
        Long getValidationRuleId();
        UUID getIngestionRunId();
        String getStatus();
        String getRuleCode();
        String getSeverity();
        String getHandlingStatus();
        String getObservedValue();
        String getExpectedValue();
        String getMessage();
        Instant getCheckedAt();
        UUID getRawPayloadId();
        UUID getResolvedByUserId();
        Instant getResolvedAt();
        String getResolutionNote();
        String getValidationTarget();
        String getSymbol();
    }

    public record ResultSummary(
            UUID id, Long validationRuleId, UUID ingestionRunId,
            String status, String ruleCode, String severity,
            String handlingStatus, String observedValue, String expectedValue,
            String message, Instant checkedAt, UUID rawPayloadId,
            UUID resolvedByUserId, Instant resolvedAt, String resolutionNote,
            String validationTarget, String symbol) {
        public static ResultSummary from(ResultRow row) {
            return new ResultSummary(
                    row.getId(), row.getValidationRuleId(), row.getIngestionRunId(),
                    row.getStatus(), row.getRuleCode(), row.getSeverity(),
                    row.getHandlingStatus(), AdminJson.cleanText(row.getObservedValue()), AdminJson.cleanText(row.getExpectedValue()),
                    AdminJson.cleanText(row.getMessage()), row.getCheckedAt(), row.getRawPayloadId(),
                    row.getResolvedByUserId(), row.getResolvedAt(), AdminJson.cleanText(row.getResolutionNote()),
                    row.getValidationTarget(), row.getSymbol());
        }
    }

    public interface VersionRow {
        UUID getId();
        String getDataDomain();
        String getVersionCode();
        String getStatus();
        UUID getParentDataVersionId();
        UUID getIngestionRunId();
        Instant getEffectiveFrom();
        Instant getEffectiveTo();
        Long getRowCount();
        String getChecksumSha256();
        String getNotes();
        Instant getCreatedAt();
        Instant getActivatedAt();
        String getSymbol();
        UUID getBuildRunId();
        Integer getBuildInserted();
        Integer getBuildUpdated();
        Long getBuildSkipped();
    }

    public record VersionSummary(
            UUID id, String dataDomain, String versionCode,
            String status, UUID parentDataVersionId, UUID ingestionRunId,
            Instant effectiveFrom, Instant effectiveTo, Long rowCount,
            String checksumSha256, String notes, Instant createdAt,
            Instant activatedAt, String symbol, UUID buildRunId,
            Integer buildInserted, Integer buildUpdated, Long buildSkipped) {
        public static VersionSummary from(VersionRow row) {
            return new VersionSummary(
                    row.getId(), row.getDataDomain(), row.getVersionCode(),
                    row.getStatus(), row.getParentDataVersionId(), row.getIngestionRunId(),
                    row.getEffectiveFrom(), row.getEffectiveTo(), row.getRowCount(),
                    row.getChecksumSha256(), AdminJson.cleanText(row.getNotes()), row.getCreatedAt(),
                    row.getActivatedAt(), row.getSymbol(), row.getBuildRunId(),
                    row.getBuildInserted(), row.getBuildUpdated(), row.getBuildSkipped());
        }
    }

    public record RuleSummary(
            Long id, String code, String name,
            String dataDomain, String severity, String ruleType,
            JsonNode ruleConfig, String description, Boolean isActive,
            Instant createdAt, Instant updatedAt, String executorKey) {
        public static RuleSummary from(ValidationRuleEntity row) {
            return new RuleSummary(
                    row.getId(), row.getCode(), row.getName(),
                    row.getDataDomain(), row.getSeverity(), row.getRuleType(),
                    AdminJson.safe(row.getRuleConfig()), AdminJson.cleanText(row.getDescription()), row.getIsActive(),
                    row.getCreatedAt(), row.getUpdatedAt(), row.getExecutorKey());
        }
    }

    public record Operation(@NotBlank @Size(min = 5, max = 300) String reason) {}

    public record Schedule(@jakarta.validation.constraints.NotNull Boolean enabled,
            @jakarta.validation.constraints.Pattern(regexp = "canonical|monthly") String mode) {}

    public record Visibility(@jakarta.validation.constraints.NotNull Boolean visible) {}

    public record PromptVersionRequest(@NotNull UUID basedOnId,@NotBlank @Size(max=40) String version,@NotBlank @Size(max=100000) String prompt,@NotBlank @Size(max=2000) String reason) {}

    public record PromptEnableRequest(boolean enabled,@NotBlank @Size(max=2000) String reason) {}

    public record SeedResult(int count) {}
}
