package com.hethongdata.taichinh.repository.jpa.validation;

import org.springframework.data.domain.Page;
import java.time.Instant;
import com.hethongdata.taichinh.entity.validation.ValidationResultEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface ValidationResultJpaRepository extends JpaRepository<ValidationResultEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select result from ValidationResultEntity result where result.id = :id")
    Optional<ValidationResultEntity> findForReview(@Param("id") UUID id);

    List<ValidationResultEntity> findByIngestionRunIdAndRuleCodeAndHandlingStatus(
            UUID ingestionRunId, String ruleCode, String handlingStatus);

    boolean existsByRawPayloadId(UUID rawPayloadId);

    boolean existsByRawPayloadIdAndRuleCodeAndStatus(UUID rawPayloadId, String ruleCode, String status);

    List<ValidationResultEntity> findByRawPayloadIdOrderByCheckedAtAsc(UUID rawPayloadId);

    List<ValidationResultEntity> findAllByOrderByCheckedAtDesc(Pageable pageable);

    List<ValidationResultEntity> findByStatusAndHandlingStatusOrderByCheckedAtDesc(
            String status, String handlingStatus, Pageable pageable);

    @Query(
            "select count(raw) from RawPayloadEntity raw "
                    + "where raw.ingestionRun.id = :ingestionRunId "
                    + "and exists (select result from ValidationResultEntity result "
                    + "where result.rawPayloadId = raw.id)")
    long countValidatedRawPayloadsByIngestionRunId(
            @Param("ingestionRunId") UUID ingestionRunId);

    boolean existsByIngestionRunIdAndStatusAndSeverityIn(
            UUID ingestionRunId, String status, Collection<String> severities);

    boolean existsByIngestionRunIdAndStatusAndRuleCode(
            UUID ingestionRunId, String status, String ruleCode);

    List<ValidationResultEntity> findByLlmRunIdAndValidationRoundIdAndValidationTarget(
            UUID llmRunId, UUID validationRoundId, String validationTarget);

    interface ResultRow {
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

    String RESULT_HISTORY_FILTER = """
            where (cast(:runId as uuid) is null or t.ingestion_run_id = :runId) and
              (cast(:rawPayloadId as uuid) is null or t.raw_payload_id = :rawPayloadId) and
              (:status = '' or t.result_status = :status) and
              (:validationTarget = '' or t.validation_target = :validationTarget) and
              (:severity = '' or t.severity = :severity) and
              (:handlingStatus = '' or t.handling_status = :handlingStatus) and
              (:search = '' or strpos(lower(concat_ws(' ', t.id, t.ingestion_run_id, t.raw_payload_id, t.rule_code, t.message, t.observed_value, t.expected_value, t.result_status, p.source_symbol, r.request_query_params->>'symbol')), lower(:search)) > 0)
            """;

    @Query(value = """
            select t.id as "id", t.validation_rule_id as "validationRuleId",
                   t.ingestion_run_id as "ingestionRunId", t.result_status as "status",
                   t.rule_code as "ruleCode", t.severity as "severity",
                   t.handling_status as "handlingStatus", t.observed_value as "observedValue",
                   t.expected_value as "expectedValue", t.message as "message",
                   t.checked_at as "checkedAt", t.raw_payload_id as "rawPayloadId",
                   t.resolved_by_user_id as "resolvedByUserId", t.resolved_at as "resolvedAt",
                   t.resolution_note as "resolutionNote", t.validation_target as "validationTarget",
                   coalesce(p.source_symbol, r.request_query_params->>'symbol') as "symbol"
            from validation_results t
            left join raw_payloads p on p.id = t.raw_payload_id
            left join ingestion_runs r on r.id = t.ingestion_run_id
            """ + RESULT_HISTORY_FILTER + " order by t.checked_at desc nulls last, t.id desc",
            countQuery = "select count(*) from validation_results t left join raw_payloads p on p.id = t.raw_payload_id left join ingestion_runs r on r.id = t.ingestion_run_id " + RESULT_HISTORY_FILTER, nativeQuery = true)
    Page<ResultRow> findResultHistory(
            @Param("runId") UUID runId, @Param("rawPayloadId") UUID rawPayloadId,
            @Param("status") String status, @Param("validationTarget") String validationTarget,
            @Param("severity") String severity, @Param("handlingStatus") String handlingStatus,
            @Param("search") String search, Pageable pageable);
}
