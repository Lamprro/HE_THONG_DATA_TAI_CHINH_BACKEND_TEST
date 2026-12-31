package com.hethongdata.taichinh.entity.validation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "validation_results")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ValidationResultEntity {

    @Id
    @UuidGenerator
    @Column(name = "id")
    private UUID id;

    @Column(name = "validation_rule_id", nullable = false)
    private Long validationRuleId;

    @Column(name = "ingestion_run_id")
    private UUID ingestionRunId;

    @Column(name = "result_status", nullable = false)
    private String status;

    @Column(name = "rule_code", nullable = false)
    private String ruleCode;

    @Column(name = "severity", nullable = false)
    private String severity;

    @Column(name = "handling_status", nullable = false)
    private String handlingStatus;

    @Column(name = "observed_value")
    private String observedValue;

    @Column(name = "expected_value")
    private String expectedValue;

    @Column(name = "message")
    private String message;

    @Column(name = "checked_at", nullable = false)
    private Instant checkedAt;

    @Column(name = "raw_payload_id")
    private UUID rawPayloadId;

    @Column(name = "validation_target", nullable = false)
    private String validationTarget = "RAW_PAYLOAD";

    @Column(name = "llm_run_id")
    private UUID llmRunId;

    @Column(name = "validation_round_id")
    private UUID validationRoundId;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "rule_snapshot")
    private com.fasterxml.jackson.databind.JsonNode ruleSnapshot;

    @Column(name = "resolved_by_user_id")
    private UUID resolvedByUserId;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolution_note")
    private String resolutionNote;

    public void recordReview(UUID reviewer, String note) {
        if (!"FAIL".equals(status)) {
            throw new IllegalArgumentException("Only failed validation results can be reviewed");
        }
        resolvedByUserId = reviewer;
        resolvedAt = Instant.now();
        resolutionNote = note;
    }

    public void resolveSourceReview(UUID reviewer, String note) {
        recordReview(reviewer, note);
        handlingStatus = "RESOLVED";
    }

    public static ValidationResultEntity create(
            Long ruleId,
            String ruleCode,
            String severity,
            UUID ingestionRunId,
            UUID rawPayloadId,
            String status,
            String observedValue,
            String expectedValue,
            String message) {
        ValidationResultEntity entity = new ValidationResultEntity();
        entity.validationRuleId = ruleId;
        entity.ruleCode = ruleCode;
        entity.severity = severity;
        entity.ingestionRunId = ingestionRunId;
        entity.rawPayloadId = rawPayloadId;
        entity.status = status;
        entity.handlingStatus = "FAIL".equals(status) ? "OPEN" : "NOT_REQUIRED";
        entity.observedValue = observedValue;
        entity.expectedValue = expectedValue;
        entity.message = message;
        entity.checkedAt = Instant.now();
        return entity;
    }

    /** Keeps the rule as it was applied, so a later rule change does not rewrite old evidence. */
    public static ValidationResultEntity forRule(
            ValidationRuleEntity rule, UUID ingestionRunId, UUID rawPayloadId, String status,
            String observedValue, String expectedValue, String message) {
        var result = create(rule.getId(), rule.getCode(), rule.getSeverity(), ingestionRunId, rawPayloadId,
                status, observedValue, expectedValue, message);
        result.ruleSnapshot = rule.snapshot();
        return result;
    }

    public static ValidationResultEntity forLlmOutput(
            Long ruleId, String ruleCode, String severity, UUID runId, UUID roundId, String status,
            com.fasterxml.jackson.databind.JsonNode snapshot, String observedValue, String message) {
        var result = create(ruleId, ruleCode, severity, null, null, status, observedValue, "PASS", message);
        result.validationTarget = "LLM_OUTPUT";
        result.llmRunId = runId;
        result.validationRoundId = roundId;
        result.ruleSnapshot = snapshot;
        return result;
    }
}
