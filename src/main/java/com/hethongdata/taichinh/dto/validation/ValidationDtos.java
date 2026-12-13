package com.hethongdata.taichinh.dto.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.entity.validation.DataVersionEntity;
import com.hethongdata.taichinh.entity.validation.ValidationResultEntity;
import com.hethongdata.taichinh.entity.validation.ValidationRuleEntity;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

public final class ValidationDtos {
    private ValidationDtos() {}

    public record ValidationExecutionResponse(
            UUID rawPayloadId,
            UUID ingestionRunId,
            String status,
            int passed,
            int failed,
            int skipped,
            UUID dataVersionId,
            boolean alreadyProcessed) {}

    public record ValidationRuleResponse(
            Long id, String code, String name,
            String dataDomain, String severity, String ruleType,
            JsonNode ruleConfig, String description, Boolean isActive,
            Instant createdAt, Instant updatedAt, String executorKey) {
        public static ValidationRuleResponse from(ValidationRuleEntity entity) {
            return new ValidationRuleResponse(
                    entity.getId(), entity.getCode(), entity.getName(),
                    entity.getDataDomain(), entity.getSeverity(), entity.getRuleType(),
                    entity.getRuleConfig(), entity.getDescription(), entity.getIsActive(),
                    entity.getCreatedAt(), entity.getUpdatedAt(), entity.getExecutorKey());
        }
    }

    public record ValidationResultResponse(
            UUID id, Long validationRuleId, UUID ingestionRunId,
            String status, String ruleCode, String severity,
            String handlingStatus, String observedValue, String expectedValue,
            String message, Instant checkedAt, UUID rawPayloadId,
            String validationTarget, UUID llmRunId, UUID validationRoundId,
            JsonNode ruleSnapshot, UUID resolvedByUserId, Instant resolvedAt,
            String resolutionNote) {
        public static ValidationResultResponse from(ValidationResultEntity entity) {
            return new ValidationResultResponse(
                    entity.getId(), entity.getValidationRuleId(), entity.getIngestionRunId(),
                    entity.getStatus(), entity.getRuleCode(), entity.getSeverity(),
                    entity.getHandlingStatus(), entity.getObservedValue(), entity.getExpectedValue(),
                    entity.getMessage(), entity.getCheckedAt(), entity.getRawPayloadId(),
                    entity.getValidationTarget(), entity.getLlmRunId(), entity.getValidationRoundId(),
                    entity.getRuleSnapshot(), entity.getResolvedByUserId(), entity.getResolvedAt(),
                    entity.getResolutionNote());
        }
    }

    public record DataVersionResponse(
            UUID id, String dataDomain, String versionCode,
            String status, UUID parentDataVersionId, UUID ingestionRunId,
            Instant effectiveFrom, Instant effectiveTo, Long rowCount,
            String checksumSha256, String notes, Instant createdAt,
            Instant activatedAt, Instant reviewedAt, UUID reviewedByUserId) {
        public static DataVersionResponse from(DataVersionEntity entity) {
            return new DataVersionResponse(
                    entity.getId(), entity.getDataDomain(), entity.getVersionCode(),
                    entity.getStatus(), entity.getParentDataVersionId(), entity.getIngestionRunId(),
                    entity.getEffectiveFrom(), entity.getEffectiveTo(), entity.getRowCount(),
                    entity.getChecksumSha256(), entity.getNotes(), entity.getCreatedAt(),
                    entity.getActivatedAt(), entity.getReviewedAt(), entity.getReviewedByUserId());
        }
    }

    public record SourceReview(@NotNull Boolean accept, String reason) {}

    public record RuleUpdateRequest(
            String name,
            String severity,
            String description,
            Boolean active,
            JsonNode ruleConfig) {}
}
