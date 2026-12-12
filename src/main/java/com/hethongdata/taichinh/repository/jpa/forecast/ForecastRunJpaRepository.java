package com.hethongdata.taichinh.repository.jpa.forecast;

import com.hethongdata.taichinh.repository.jpa.llm.RunAuditRepository;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;

public interface ForecastRunJpaRepository extends RunAuditRepository {
  @Query(value = """
      SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(concat('forecast:',cast(:security as text)),0))
      """, nativeQuery = true)
  Integer lock(@Param("security") UUID security);

  @Query(value = """
      SELECT id,llm_run_id,validation_round_id FROM llm_results WHERE source_domain='FINANCIAL' AND security_id=:securityId AND input_hash=:hash ORDER BY is_current DESC,created_at DESC LIMIT 1
      """, nativeQuery = true)
  List<Map<String, Object>> findCached(@Param("securityId") UUID securityId, @Param("hash") String hash);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='FAILED',finished_at=now(),error_message='RUN_LEASE_EXPIRED' WHERE security_id=:securityId AND news_article_id IS NULL AND status='RUNNING' AND created_at<now()-interval '10 minutes'
      """, nativeQuery = true)
  void expireRunning(@Param("securityId") UUID securityId);

  @Query(value = """
      SELECT id FROM llm_runs WHERE security_id=:securityId AND news_article_id IS NULL AND status IN ('RUNNING','PENDING_VALIDATION')
      """, nativeQuery = true)
  List<UUID> findActiveRuns(@Param("securityId") UUID securityId);

  @Query(value = """
      SELECT count(*) FROM llm_runs WHERE security_id=:securityId AND input_hash=:hash AND status IN ('FAILED','REJECTED')
      """, nativeQuery = true)
  int countFailed(@Param("securityId") UUID securityId, @Param("hash") String hash);

  @Modifying
  @Query(value = """
      INSERT INTO llm_runs(id,operation_type,provider,model_name,prompt_version,status,input_hash,request_metadata,response_metadata,created_at,prompt_template_id,task_code,company_id,security_id,request_payload) VALUES (:run,'FINANCIAL_EXPLAIN','GEMINI',:model,:version,'RUNNING',:hash,cast(:metadataJson AS jsonb),cast('{}' as jsonb),now(),:templateId,:task,:companyId,:securityId,cast(:requestJson AS jsonb))
      """, nativeQuery = true)
  void insertRunning(@Param("run") UUID run,
      @Param("model") String model,
      @Param("version") String version,
      @Param("hash") String hash,
      @Param("metadataJson") String metadataJson,
      @Param("templateId") UUID templateId,
      @Param("task") String task,
      @Param("companyId") UUID companyId,
      @Param("securityId") UUID securityId,
      @Param("requestJson") String requestJson);

  default boolean stage(
      UUID run,
      String envelopeJson,
      String outputText,
      int httpStatus,
      Integer inputTokens,
      Integer outputTokens,
      int latency,
      String selectedModel) {
    return stageCount(run, envelopeJson, outputText, httpStatus, inputTokens, outputTokens, latency, selectedModel) == 1;
  }

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='PENDING_VALIDATION',response_payload=cast(:envelopeJson AS jsonb),response_text=:outputText,http_status=:httpStatus,input_tokens=:inputTokens,output_tokens=:outputTokens,latency_ms=:latency,model_name=coalesce(:selectedModel,model_name) WHERE id=:run AND status='RUNNING'
      """, nativeQuery = true)
  int stageCount(@Param("run") UUID run,
      @Param("envelopeJson") String envelopeJson,
      @Param("outputText") String outputText,
      @Param("httpStatus") int httpStatus,
      @Param("inputTokens") Integer inputTokens,
      @Param("outputTokens") Integer outputTokens,
      @Param("latency") int latency,
      @Param("selectedModel") String selectedModel);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='FAILED',finished_at=now(),error_message=:error WHERE id=:run AND status='RUNNING'
      """, nativeQuery = true)
  void fail(@Param("run") UUID run, @Param("error") String error);

  @Query(value = """
      SELECT * FROM llm_runs WHERE id=:run AND task_code=:task
      """, nativeQuery = true)
  List<Map<String, Object>> findForecastRunById(@Param("run") UUID run, @Param("task") String task);

  @Query(value = """
      SELECT * FROM llm_runs WHERE id=:run FOR UPDATE
      """, nativeQuery = true)
  List<Map<String, Object>> findForecastRunByIdForUpdate(@Param("run") UUID run);

  @Query(value = """
      SELECT id FROM llm_results WHERE llm_run_id=:run AND is_current
      """, nativeQuery = true)
  List<UUID> findCurrentResultIds(@Param("run") UUID run);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status=:status,finished_at=now(),validation_round_id=:round,validation_errors=cast(:errorsJson AS jsonb),error_message=:errorMessage WHERE id=:run
      """, nativeQuery = true)
  void updatePendingValidationRun(@Param("run") UUID run,
      @Param("status") String status,
      @Param("round") UUID round,
      @Param("errorsJson") String errorsJson,
      @Param("errorMessage") String errorMessage);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET validation_round_id=:round WHERE id=:run
      """, nativeQuery = true)
  void updateValidationRound(@Param("run") UUID run, @Param("round") UUID round);

  @Modifying
  @Query(value = """
      UPDATE llm_results SET validation_round_id=:round,validation_policy_hash=:policy,input_hash=:hash,quality_status=:qualityStatus WHERE llm_run_id=:run
      """, nativeQuery = true)
  void updateResultOnSuccess(@Param("run") UUID run,
      @Param("round") UUID round,
      @Param("policy") String policy,
      @Param("hash") String hash,
      @Param("qualityStatus") String qualityStatus);

  @Query(value = """
      SELECT count(*) FROM llm_results WHERE llm_run_id=:run OR (security_id=:security AND task_code=:task AND forecast_period_end=:periodEnd AND target_scope=:targetScope AND is_current)
      """, nativeQuery = true)
  int countSupersededResults(@Param("run") UUID run,
      @Param("security") UUID security,
      @Param("task") String task,
      @Param("periodEnd") LocalDate periodEnd,
      @Param("targetScope") String targetScope);

  @Query(value = """
      SELECT count(*) FROM llm_results WHERE source_domain='FINANCIAL' AND security_id=:security AND task_code=:task AND forecast_period_end=:periodEnd AND target_scope=:targetScope AND is_current AND as_of_date>:asOfDate
      """, nativeQuery = true)
  int countNewerCutoffResults(@Param("security") UUID security,
      @Param("task") String task,
      @Param("periodEnd") LocalDate periodEnd,
      @Param("targetScope") String targetScope,
      @Param("asOfDate") LocalDate asOfDate);

  @Modifying
  @Query(value = """
      UPDATE llm_results SET is_current=false WHERE source_domain='FINANCIAL' AND security_id=:security AND task_code=:task AND forecast_period_end=:periodEnd AND target_scope=:targetScope AND is_current
      """, nativeQuery = true)
  void retireCurrentResults(@Param("security") UUID security,
      @Param("task") String task,
      @Param("periodEnd") LocalDate periodEnd,
      @Param("targetScope") String targetScope);

  @Modifying
  @Query(value = """
      INSERT INTO llm_results(id,llm_run_id,prompt_template_id,task_code,source_domain,company_id,security_id,as_of_date,source_hash,input_hash,schema_version,overview,result_json,quality_status,validation_round_id,validation_policy_hash,forecast_period_start,forecast_period_end,target_scope,is_current) VALUES (:id,:run,:templateId,:task,'FINANCIAL',:companyId,:securityId,:asOfDate,:sourceHash,:inputHash,:schemaVersion,:overview,cast(:resultJson AS jsonb),:qualityStatus,:round,:policy,:periodStart,:periodEnd,:targetScope,:publish)
      """, nativeQuery = true)
  void insertResult(@Param("id") UUID id,
      @Param("run") UUID run,
      @Param("templateId") UUID templateId,
      @Param("task") String task,
      @Param("companyId") UUID companyId,
      @Param("securityId") UUID securityId,
      @Param("asOfDate") LocalDate asOfDate,
      @Param("sourceHash") String sourceHash,
      @Param("inputHash") String inputHash,
      @Param("schemaVersion") String schemaVersion,
      @Param("overview") String overview,
      @Param("resultJson") String resultJson,
      @Param("qualityStatus") String qualityStatus,
      @Param("round") UUID round,
      @Param("policy") String policy,
      @Param("periodStart") LocalDate periodStart,
      @Param("periodEnd") LocalDate periodEnd,
      @Param("targetScope") String targetScope,
      @Param("publish") boolean publish);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='SUCCESS',validation_errors=cast('[]' as jsonb),error_message=null WHERE id=:run
      """, nativeQuery = true)
  void updateRunSuccess(@Param("run") UUID run);

  @Query(value = """
      SELECT cast(row_to_json(v) as text) FROM validation_results v WHERE llm_run_id=:runId ORDER BY checked_at,rule_code
      """, nativeQuery = true)
  List<String> findValidationResultsJson(@Param("runId") UUID runId);

  @Query(value = """
      SELECT r.* FROM llm_results r JOIN llm_prompt_templates t ON t.id=r.prompt_template_id AND t.enabled WHERE r.source_domain='FINANCIAL' AND r.security_id=:security AND r.is_current AND r.validation_policy_hash=:policy AND r.validation_round_id IS NOT NULL AND (cast(:periodEnd AS date) IS NULL OR r.forecast_period_end=cast(:periodEnd AS date)) ORDER BY r.as_of_date DESC,r.created_at DESC LIMIT greatest(1,least(50,:limit))
      """, nativeQuery = true)
  List<Map<String, Object>> findResults(@Param("security") UUID security,
      @Param("policy") String policy,
      @Param("periodEnd") LocalDate periodEnd,
      @Param("limit") int limit);

  @Query(value = """
      SELECT cast(request_metadata as text) FROM llm_runs WHERE id=:run
      """, nativeQuery = true)
  String findRequestMetadata(@Param("run") UUID run);

  @Query(value = """
      SELECT (request_metadata->'forecast_request')::text FROM llm_runs
      WHERE id=:run AND task_code=:task AND status IN ('FAILED','REJECTED')
        AND jsonb_typeof(request_metadata->'forecast_request')='object'
      """, nativeQuery = true)
  Optional<String> findRetryRequest(@Param("run") UUID run, @Param("task") String task);

  @Query(value = """
      SELECT id FROM llm_runs WHERE task_code=:task AND status='PENDING_VALIDATION' ORDER BY created_at LIMIT greatest(1,least(50,:limit))
      """, nativeQuery = true)
  List<UUID> findPendingRuns(@Param("task") String task, @Param("limit") int limit);

  @Query(value = """
      SELECT id FROM llm_runs WHERE security_id=:security AND task_code=:task ORDER BY created_at DESC LIMIT greatest(1,least(50,:limit))
      """, nativeQuery = true)
  List<UUID> findRunsBySecurity(@Param("security") UUID security,
      @Param("task") String task,
      @Param("limit") int limit);
}
