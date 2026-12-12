package com.hethongdata.taichinh.repository.jpa.llm;

import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.HistoryPage;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.LlmRunSummary;
import java.util.*;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;

public interface LlmRunJpaRepository extends RunAuditRepository {
  @Query(value = """
      SELECT count(*)
      FROM llm_runs r LEFT JOIN securities s ON s.id=r.security_id
      LEFT JOIN news_articles a ON a.id=r.news_article_id
      WHERE r.task_code IS NOT NULL AND (:task='' OR r.task_code=:task) AND (:status='' OR r.status=:status)
        AND (:search='' OR strpos(lower(concat_ws(' ', cast(r.id as text), s.symbol, a.title)), lower(:search))>0)
      """, nativeQuery = true)
  long historyCount(@Param("task") String task, @Param("status") String status,
      @Param("search") String search);

  @Query(value = """
      SELECT r.id,r.task_code,r.status,s.symbol,r.news_article_id,a.title,r.provider,r.model_name,
             r.prompt_version,r.http_status,r.error_message,r.created_at,r.finished_at,
             coalesce(jsonb_array_length(r.attempts),0) AS attempt_count,
             r.status IN ('FAILED','REJECTED') AND (
               (r.task_code='FINANCIAL_SCENARIOS' AND coalesce(jsonb_typeof(r.request_metadata->'forecast_request')='object',false))
               OR (r.task_code IN ('NEWS_SUMMARY','NEWS_DETAIL','NEWS_FINANCIAL_FACTS') AND r.news_article_id IS NOT NULL)
             ) AS retryable
      FROM llm_runs r LEFT JOIN securities s ON s.id=r.security_id
      LEFT JOIN news_articles a ON a.id=r.news_article_id
      WHERE r.task_code IS NOT NULL AND (:task='' OR r.task_code=:task) AND (:status='' OR r.status=:status)
        AND (:search='' OR strpos(lower(concat_ws(' ', cast(r.id as text), s.symbol, a.title)), lower(:search))>0)
              ORDER BY r.created_at DESC,r.id DESC LIMIT :size OFFSET :start
      """, nativeQuery = true)
  List<jakarta.persistence.Tuple> historyRows(@Param("task") String task, @Param("status") String status,
      @Param("search") String search, @Param("size") int size, @Param("start") long start);

  default HistoryPage<LlmRunSummary> history(String task, String status, String search, int page, int size) {
    var rows = historyRows(task, status, search, size, (long) page * size).stream().map(rs ->
        new LlmRunSummary(rs.get("id", UUID.class), Objects.toString(rs.get("task_code"), null), Objects.toString(rs.get("status"), null),
            Objects.toString(rs.get("symbol"), null), rs.get("news_article_id", UUID.class), Objects.toString(rs.get("title"), null),
            Objects.toString(rs.get("provider"), null), Objects.toString(rs.get("model_name"), null), Objects.toString(rs.get("prompt_version"), null),
            rs.get("http_status", Integer.class), ((Number) rs.get("attempt_count")).intValue(), Objects.toString(rs.get("error_message"), null),
            RunAuditRepository.instant(rs.get("created_at")),
            RunAuditRepository.instant(rs.get("finished_at")),
            Boolean.TRUE.equals(rs.get("retryable")))).toList();
    return new HistoryPage<>(rows, historyCount(task, status, search));
  }

  @Query(value = """
      SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(concat(cast(:article as text), ':', :task),0))
      """, nativeQuery = true)
  Integer lock(@Param("article") UUID article, @Param("task") String task);

  @Query(value = """
      SELECT cast(row_to_json(result) as text) FROM (
        SELECT id, task_code, source_domain, quality_status, is_current, created_at, overview, result_json,
               to_jsonb(r)->'as_of_date' AS as_of_date, to_jsonb(r)->'forecast_period_start' AS forecast_period_start,
               to_jsonb(r)->'forecast_period_end' AS forecast_period_end, to_jsonb(r)->'target_scope' AS target_scope
        FROM llm_results r WHERE llm_run_id=:run ORDER BY created_at DESC,id DESC
      ) result
      """, nativeQuery = true)
  List<String> findWrittenResults(@Param("run") UUID run);

  @Query(value = """
      SELECT cast(row_to_json(article) as text) FROM (
        SELECT a.id, a.title, a.published_at, a.updated_at, a.content_text
        FROM news_articles a JOIN llm_runs r ON r.news_article_id=a.id
        WHERE r.id=:run AND r.task_code='NEWS_CONTENT_RECOVERY' AND r.status='SUCCESS'
          AND a.metadata->>'recovery_run_id'=cast(r.id as text)
      ) article
      """, nativeQuery = true)
  Optional<String> findRecoveredArticle(@Param("run") UUID run);

  @Query(value = """
      SELECT id,llm_run_id FROM llm_results WHERE news_article_id=:article AND task_code=:task AND input_hash=:inputHash AND is_current
      """, nativeQuery = true)
  List<Map<String, Object>> findCachedResult(@Param("article") UUID article,
      @Param("task") String task,
      @Param("inputHash") String inputHash);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='FAILED',error_message='RUN_LEASE_EXPIRED',finished_at=now()
      WHERE news_article_id=:article AND task_code=:task AND status='RUNNING' AND created_at < now()-interval '10 minutes'
      """, nativeQuery = true)
  void expireRunningLeases(@Param("article") UUID article, @Param("task") String task);

  @Query(value = """
      SELECT id FROM llm_runs WHERE news_article_id=:article AND task_code=:task AND status IN ('RUNNING','PENDING_VALIDATION')
      """, nativeQuery = true)
  List<UUID> findActiveRuns(@Param("article") UUID article, @Param("task") String task);

  @Query(value = """
      SELECT count(*) FROM llm_runs WHERE news_article_id=:article AND task_code=:task AND input_hash=:inputHash AND status IN ('FAILED','REJECTED')
      """, nativeQuery = true)
  Integer countFailedAttempts(@Param("article") UUID article,
      @Param("task") String task,
      @Param("inputHash") String inputHash);

  @Modifying
  @Query(value = """
      INSERT INTO llm_runs(id,operation_type,provider,model_name,prompt_version,status,input_hash,request_metadata,
          response_metadata,created_at,prompt_template_id,task_code,news_article_id,request_payload)
      VALUES (:run,:operation,'GEMINI',:model,:version,'RUNNING',:inputHash,cast(:metadataJson AS jsonb),cast('{}' as jsonb),now(),:templateId,:task,:article,cast(:requestJson AS jsonb))
      """, nativeQuery = true)
  void insertRunningRun(@Param("run") UUID run,
      @Param("operation") String operation,
      @Param("model") String model,
      @Param("version") String version,
      @Param("inputHash") String inputHash,
      @Param("metadataJson") String metadataJson,
      @Param("templateId") UUID templateId,
      @Param("task") String task,
      @Param("article") UUID article,
      @Param("requestJson") String requestJson);

  default boolean stageResponse(
      UUID run,
      String rawJson,
      String outputText,
      int httpStatus,
      Integer inputTokens,
      Integer outputTokens,
      int latency,
      String selectedModel,
      String readinessJson) {
    return stageResponseCount(run, rawJson, outputText, httpStatus, inputTokens, outputTokens, latency, selectedModel, readinessJson) == 1;
  }

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='PENDING_VALIDATION',response_payload=cast(:rawJson AS jsonb),response_text=:outputText,http_status=:httpStatus,
          input_tokens=:inputTokens,output_tokens=:outputTokens,latency_ms=:latency,model_name=coalesce(:selectedModel,model_name),validation_errors=cast(:readinessJson AS jsonb)
      WHERE id=:run AND status='RUNNING'
      """, nativeQuery = true)
  int stageResponseCount(@Param("run") UUID run,
      @Param("rawJson") String rawJson,
      @Param("outputText") String outputText,
      @Param("httpStatus") int httpStatus,
      @Param("inputTokens") Integer inputTokens,
      @Param("outputTokens") Integer outputTokens,
      @Param("latency") int latency,
      @Param("selectedModel") String selectedModel,
      @Param("readinessJson") String readinessJson);

  @Query(value = """
      SELECT status FROM llm_runs WHERE id=:run FOR UPDATE
      """, nativeQuery = true)
  String findStatusForUpdate(@Param("run") UUID run);

  @Query(value = """
      SELECT id FROM llm_results WHERE llm_run_id=:run AND is_current
      """, nativeQuery = true)
  List<UUID> findCurrentResultIdsByRunId(@Param("run") UUID run);

  @Query(value = """
      SELECT id FROM news_articles WHERE id=:article FOR SHARE
      """, nativeQuery = true)
  UUID lockNewsArticleForShare(@Param("article") UUID article);

  @Query(value = """
      SELECT EXISTS(SELECT id FROM llm_prompt_templates WHERE id=:templateId AND enabled AND checksum=:checksum)
      """, nativeQuery = true)
  boolean isTemplateActive(@Param("templateId") UUID templateId, @Param("checksum") String checksum);

  @Query(value = """
      SELECT request_metadata->>'validation_policy' FROM llm_runs WHERE id=:run
      """, nativeQuery = true)
  String findValidationPolicy(@Param("run") UUID run);

  @Query(value = """
      SELECT coalesce(metadata->>'recovery_assessment'='PARTIAL',false) FROM news_articles WHERE id=:article
      """, nativeQuery = true)
  boolean isArticleRecoveryAssessmentPartial(@Param("article") UUID article);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status=:status,response_payload=cast(:rawJson AS jsonb),response_text=:outputText,validation_errors=cast(:errorsJson AS jsonb),
          http_status=:httpStatus,input_tokens=:inputTokens,output_tokens=:outputTokens,latency_ms=:latency,finished_at=now(),error_message=:errorMessage,
          model_name=coalesce(:selectedModel,model_name),validation_round_id=:validationRoundId WHERE id=:run
      """, nativeQuery = true)
  void updateRunFinished(@Param("run") UUID run,
      @Param("status") String status,
      @Param("rawJson") String rawJson,
      @Param("outputText") String outputText,
      @Param("errorsJson") String errorsJson,
      @Param("httpStatus") int httpStatus,
      @Param("inputTokens") Integer inputTokens,
      @Param("outputTokens") Integer outputTokens,
      @Param("latency") int latency,
      @Param("errorMessage") String errorMessage,
      @Param("selectedModel") String selectedModel,
      @Param("validationRoundId") UUID validationRoundId);

  @Modifying
  @Query(value = """
      UPDATE llm_results SET is_current=false WHERE news_article_id=:article AND task_code=:task AND is_current
      """, nativeQuery = true)
  void retireResults(@Param("article") UUID article, @Param("task") String task);

  @Modifying
  @Query(value = """
      INSERT INTO llm_results(id,llm_run_id,prompt_template_id,task_code,source_domain,news_article_id,
          source_hash,input_hash,schema_version,overview,result_json,quality_status,validation_round_id,validation_policy_hash)
      VALUES (:result,:run,:templateId,:task,'NEWS',:article,:sourceHash,:inputHash,:schemaVersion,:overview,cast(:outputJson AS jsonb),:qualityStatus,:validationRoundId,:validationPolicyHash)
      """, nativeQuery = true)
  void insertResult(@Param("result") UUID result,
      @Param("run") UUID run,
      @Param("templateId") UUID templateId,
      @Param("task") String task,
      @Param("article") UUID article,
      @Param("sourceHash") String sourceHash,
      @Param("inputHash") String inputHash,
      @Param("schemaVersion") String schemaVersion,
      @Param("overview") String overview,
      @Param("outputJson") String outputJson,
      @Param("qualityStatus") String qualityStatus,
      @Param("validationRoundId") UUID validationRoundId,
      @Param("validationPolicyHash") String validationPolicyHash);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='FAILED',finished_at=now(),error_message=:category,latency_ms=:latency WHERE id=:run AND status='RUNNING'
      """, nativeQuery = true)
  void failRun(@Param("run") UUID run,
      @Param("category") String category,
      @Param("latency") int latency);

  @Query(value = """
      SELECT r.id,r.task_code,cast(r.result_json as text) as result_json,r.quality_status,r.created_at,r.validation_policy_hash FROM llm_results r
      JOIN llm_prompt_templates t ON t.id=r.prompt_template_id AND t.enabled
      WHERE r.news_article_id=:article AND r.is_current AND r.source_hash=:sourceHash AND r.validation_round_id IS NOT NULL
          AND EXISTS (SELECT 1 FROM validation_results v WHERE v.llm_run_id=r.llm_run_id
              AND v.validation_round_id=r.validation_round_id)
          AND NOT EXISTS (SELECT 1 FROM validation_results v WHERE v.llm_run_id=r.llm_run_id
              AND v.validation_round_id=r.validation_round_id AND v.result_status='FAIL' AND v.severity IN ('ERROR','CRITICAL'))
      ORDER BY r.task_code
      """, nativeQuery = true)
  List<Map<String, Object>> findPassingResults(@Param("article") UUID article, @Param("sourceHash") String sourceHash);

  @Query(value = """
      SELECT task_code FROM llm_runs WHERE id=:run
      """, nativeQuery = true)
  String findTaskCode(@Param("run") UUID run);

  @Query(value = """
      SELECT * FROM llm_runs WHERE id=:run
      """, nativeQuery = true)
  List<Map<String, Object>> findRunById(@Param("run") UUID run);

  @Query(value = """
      SELECT * FROM llm_runs WHERE id=:run FOR UPDATE
      """, nativeQuery = true)
  List<Map<String, Object>> findRunByIdForUpdate(@Param("run") UUID run);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET validation_round_id=:roundId WHERE id=:run
      """, nativeQuery = true)
  void updateRunValidationRound(@Param("run") UUID run, @Param("roundId") UUID roundId);

  @Modifying
  @Query(value = """
      UPDATE llm_results SET validation_round_id=:roundId,validation_policy_hash=:policy,input_hash=:inputHash WHERE llm_run_id=:run
      """, nativeQuery = true)
  void updateResultOnSuccess(@Param("run") UUID run,
      @Param("roundId") UUID roundId,
      @Param("policy") String policy,
      @Param("inputHash") String inputHash);

  @Query(value = """
      SELECT count(*) FROM llm_results WHERE llm_run_id=:run OR (news_article_id=:article AND task_code=:task AND is_current)
      """, nativeQuery = true)
  Integer countExistingResultsForArticle(@Param("run") UUID run,
      @Param("article") UUID article,
      @Param("task") String task);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='SUCCESS',validation_errors=cast('[]' as jsonb),error_message=null WHERE id=:run
      """, nativeQuery = true)
  void updateRunValidationSuccess(@Param("run") UUID run);

  @Query(value = """
      SELECT cast(row_to_json(r) as text) FROM llm_runs r WHERE id=:run
      """, nativeQuery = true)
  Optional<String> findRunJson(@Param("run") UUID run);

  @Query(value = """
      SELECT cast(row_to_json(v) as text) FROM validation_results v WHERE llm_run_id=:run ORDER BY checked_at,rule_code
      """, nativeQuery = true)
  List<String> findValidationResultsJson(@Param("run") UUID run);
}
