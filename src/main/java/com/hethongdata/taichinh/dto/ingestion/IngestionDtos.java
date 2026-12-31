package com.hethongdata.taichinh.dto.ingestion;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.application.port.model.ExternalFetchRequest;
import com.hethongdata.taichinh.application.port.model.ExternalOperation;
import com.hethongdata.taichinh.entity.ingestion.IngestionJobEntity;
import com.hethongdata.taichinh.entity.ingestion.IngestionRunEntity;
import com.hethongdata.taichinh.entity.ingestion.RawPayloadEntity;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

public final class IngestionDtos {
    private IngestionDtos() {}

    public record CreateIngestionJobRequest(
            @NotBlank String dataSourceCode,
            @NotBlank String code,
            @NotBlank String name,
            @NotBlank String datasetType,
            String cronExpression,
            @NotNull JsonNode parameters,
            @PositiveOrZero Short maxRetries,
            @Positive Integer timeoutSeconds,
            Boolean active) {}

    public record IngestionExecutionResponse(
            UUID runId,
            UUID rawPayloadId,
            String status,
            int upstreamStatus,
            String contentType,
            String checksumSha256,
            boolean duplicateChecksum) {}

    public record IngestionJobResponse(
            UUID id,
            long dataSourceId,
            String dataSourceCode,
            String code,
            String name,
            String datasetType,
            String cronExpression,
            JsonNode parameters,
            short maxRetries,
            int timeoutSeconds,
            boolean active,
            Instant createdAt) {

        public static IngestionJobResponse from(IngestionJobEntity entity) {
            return new IngestionJobResponse(
                    entity.getId(),
                    entity.getDataSource().getId(),
                    entity.getDataSource().getCode(),
                    entity.getCode(),
                    entity.getName(),
                    entity.getDatasetType(),
                    entity.getCronExpression(),
                    entity.getParameters(),
                    entity.getMaxRetries(),
                    entity.getTimeoutSeconds(),
                    entity.isActive(),
                    entity.getCreatedAt());
        }
    }

    public record IngestionRunResponse(
            UUID id,
            UUID ingestionJobId,
            long dataSourceId,
            String triggerType,
            String status,
            Instant startedAt,
            Instant finishedAt,
            JsonNode requestQueryParams,
            int fetchedCount,
            int insertedCount,
            int updatedCount,
            int rejectedCount,
            int errorCount,
            String errorMessage,
            JsonNode metadata,
            String requestMethod,
            String requestUrl,
            Integer responseHttpStatus,
            String responseContentType,
            Instant createdAt) {

        public static IngestionRunResponse from(IngestionRunEntity entity) {
            return new IngestionRunResponse(
                    entity.getId(),
                    entity.getIngestionJob() == null ? null : entity.getIngestionJob().getId(),
                    entity.getDataSource().getId(),
                    entity.getTriggerType(),
                    entity.getStatus().name(),
                    entity.getStartedAt(),
                    entity.getFinishedAt(),
                    entity.getRequestQueryParams(),
                    entity.getFetchedCount(),
                    entity.getInsertedCount(),
                    entity.getUpdatedCount(),
                    entity.getRejectedCount(),
                    entity.getErrorCount(),
                    entity.getErrorMessage(),
                    entity.getMetadata(),
                    entity.getRequestMethod(),
                    entity.getRequestUrl(),
                    entity.getResponseHttpStatus(),
                    entity.getResponseContentType(),
                    entity.getCreatedAt());
        }
    }

    public record ManualIngestionRequest(
            @NotNull ExternalOperation operation,
            String provider,
            String dataSourceCode,
            String symbol,
            LocalDate startDate,
            LocalDate endDate,
            String interval,
            Map<String, String> parameters,
            String exchange) {

        /** A misspelled field would otherwise be dropped and the wrong data fetched. */
        @JsonAnySetter
        void unknownField(String name, Object value) {
            throw new IllegalArgumentException("Unknown field: " + name);
        }

        public ExternalFetchRequest toFetchRequest() {
            return new ExternalFetchRequest(operation, provider, symbol, startDate, endDate, interval, safeParameters());
        }

        public Map<String, String> safeParameters() {
            return parameters == null ? Map.of() : Map.copyOf(parameters);
        }
    }

    public record RawPayloadResponse(
            UUID id,
            UUID ingestionRunId,
            long dataSourceId,
            String externalKey,
            String entityType,
            String sourceSymbol,
            String sourceUrl,
            String contentType,
            Object body,
            String checksumSha256,
            Instant fetchedAt,
            Instant createdAt) {

        public static RawPayloadResponse from(RawPayloadEntity entity, boolean includeBody) {
            Object body =
                    includeBody
                            ? (entity.getPayload() != null ? entity.getPayload() : entity.getRawText())
                            : null;
            return new RawPayloadResponse(
                    entity.getId(),
                    entity.getIngestionRun().getId(),
                    entity.getDataSource().getId(),
                    entity.getExternalKey(),
                    entity.getEntityType(),
                    entity.getSourceSymbol(),
                    entity.getSourceUrl(),
                    entity.getContentType(),
                    body,
                    entity.getChecksumSha256(),
                    entity.getFetchedAt(),
                    entity.getCreatedAt());
        }
    }

    public record UpdateIngestionJobActivationRequest(
            @NotNull Boolean active) {}
}
