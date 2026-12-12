package com.hethongdata.taichinh.dto.admin;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.entity.admin.AdminCommandEntity;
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

    public record HistoryPage<T>(List<T> content, long totalElements) {}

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
}
