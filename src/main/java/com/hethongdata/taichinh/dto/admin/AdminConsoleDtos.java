package com.hethongdata.taichinh.dto.admin;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.entity.admin.AdminCommandEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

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
        public static CommandResponse from(AdminCommandEntity row, Function<String, JsonNode> decode) {
            return new CommandResponse(
                    row.getId(), row.getIdempotencyKey(), row.getAction(), row.getResourceKey(),
                    row.getReason(), row.getPrincipal(), row.getStatus(),
                    decode.apply(row.getRequestJson()), decode.apply(row.getResultJson()),
                    decode.apply(row.getProgressJson()), row.getParentCommandId(), row.getErrorMessage(),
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

    public record AiCommandSummary(UUID id, String action, String resourceKey, String status,
            String outcome, String errorMessage, Instant createdAt) {}

    public record ReasonRequest(String reason) {}

    public record RetryRequest(UUID idempotencyKey, String reason, boolean reviewed) {}

    public record Summary(List<JobCount> jobs, List<StatusCount> commands, List<StatusCount> runs,
            List<VersionCount> versions, List<ValidationCount> validation) {}

    public record JobCount(@JsonProperty("is_active") Boolean active, long count) {}

    public record StatusCount(String status, long count) {}

    public record VersionCount(@JsonProperty("data_domain") String dataDomain, String status, long count) {}

    public record ValidationCount(@JsonProperty("validation_target") String validationTarget,
            @JsonProperty("result_status") String resultStatus, long count) {}

    public record IssueReview(UUID id, @JsonProperty("event_type") String eventType, String reason,
            String principal, @JsonProperty("created_at") Instant createdAt) {}

    public record ReviewReceipt(UUID id, UUID validationResultId, boolean validationStatusChanged) {}

    public record NewsCandidate(UUID articleId, String title, @JsonProperty("published_at") Instant publishedAt) {}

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

    public record CommandSummary(
            UUID id, String action, String status,
            @JsonProperty("created_at") Instant createdAt, String reason, String principal,
            @JsonProperty("started_at") Instant startedAt) {}

    public record RunSummary(
            UUID id, UUID ingestionJobId, Long dataSourceId,
            String sourceCode, String status, Instant startedAt,
            Integer fetchedCount, Integer insertedCount, Integer updatedCount,
            Long skippedCount, Integer errorCount, String symbol) {}

    public record ResultSummary(
            UUID id, Long validationRuleId, UUID ingestionRunId,
            String status, String ruleCode, String severity,
            String handlingStatus, String observedValue, String expectedValue,
            String message, Instant checkedAt, UUID rawPayloadId,
            UUID resolvedByUserId, Instant resolvedAt, String resolutionNote,
            String validationTarget, String symbol) {}

    public record VersionSummary(
            UUID id, String dataDomain, String versionCode,
            String status, UUID parentDataVersionId, UUID ingestionRunId,
            Instant effectiveFrom, Instant effectiveTo, Long rowCount,
            String checksumSha256, String notes, Instant createdAt,
            Instant activatedAt, String symbol, UUID buildRunId,
            Integer buildInserted, Integer buildUpdated, Long buildSkipped) {}

    public record RuleSummary(
            Long id, String code, String name,
            String dataDomain, String severity, String ruleType,
            JsonNode ruleConfig, String description, Boolean isActive,
            Instant createdAt, Instant updatedAt, String executorKey) {}
}
