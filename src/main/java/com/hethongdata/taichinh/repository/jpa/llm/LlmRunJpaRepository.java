package com.hethongdata.taichinh.repository.jpa.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.HistoryPage;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.LlmRunSummary;
import com.hethongdata.taichinh.service.llm.LlmGateway;
import com.hethongdata.taichinh.service.llm.LlmJson;
import com.hethongdata.taichinh.service.llm.LlmPromptCatalog;
import java.util.*;
import com.hethongdata.taichinh.repository.jpa.NativeQueries;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

@Repository
public class LlmRunJpaRepository {
  private final NativeQueries db;

  public LlmRunJpaRepository(EntityManager entities) {
    this.db = new NativeQueries(entities);
  }

  public HistoryPage<LlmRunSummary> history(String task, String status, String search, int page, int size) {
    String from = """
        FROM llm_runs r LEFT JOIN securities s ON s.id=r.security_id
        LEFT JOIN news_articles a ON a.id=r.news_article_id
        WHERE r.task_code IS NOT NULL AND (?1='' OR r.task_code=?2) AND (?3='' OR r.status=?4)
          AND (?5='' OR strpos(lower(concat_ws(' ', r.id::text, s.symbol, a.title)), lower(?6))>0)
        """;
    var total = db.required("SELECT count(*) " + from, Long.class, task, task, status, status, search, search);
    var rows = db.project("""
        SELECT r.id,r.task_code,r.status,s.symbol,r.news_article_id,a.title,r.provider,r.model_name,
               r.prompt_version,r.http_status,r.error_message,r.created_at,r.finished_at,
               coalesce(jsonb_array_length(r.attempts),0) AS attempt_count,
               r.status IN ('FAILED','REJECTED') AND (
                 (r.task_code='FINANCIAL_SCENARIOS' AND coalesce(jsonb_typeof(r.request_metadata->'forecast_request')='object',false))
                 OR (r.task_code IN ('NEWS_SUMMARY','NEWS_DETAIL','NEWS_FINANCIAL_FACTS') AND r.news_article_id IS NOT NULL)
               ) AS retryable
        """ + from + " ORDER BY r.created_at DESC,r.id DESC LIMIT ?7 OFFSET ?8", rs ->
        new LlmRunSummary(rs.get("id", UUID.class), NativeQueries.text(rs.get("task_code")), NativeQueries.text(rs.get("status")),
            NativeQueries.text(rs.get("symbol")), rs.get("news_article_id", UUID.class), NativeQueries.text(rs.get("title")),
            NativeQueries.text(rs.get("provider")), NativeQueries.text(rs.get("model_name")), NativeQueries.text(rs.get("prompt_version")),
            rs.get("http_status", Integer.class), ((Number) rs.get("attempt_count")).intValue(), NativeQueries.text(rs.get("error_message")),
            NativeQueries.timestamp(rs.get("created_at")).toInstant(),
            Optional.ofNullable(NativeQueries.timestamp(rs.get("finished_at"))).map(java.sql.Timestamp::toInstant).orElse(null),
            Boolean.TRUE.equals(rs.get("retryable"))), task, task, status, status, search, search, size, (long) page * size);
    return new HistoryPage<>(rows, total == null ? 0 : total);
  }

  public void lock(UUID article, String task) {
    db.maps("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?1,0))", article + ":" + task);
  }

  public List<String> findWrittenResults(UUID run) {
    return db.project("""
        SELECT row_to_json(result)::text FROM (
          SELECT id, task_code, source_domain, quality_status, is_current, created_at, overview, result_json,
                 to_jsonb(r)->'as_of_date' AS as_of_date, to_jsonb(r)->'forecast_period_start' AS forecast_period_start,
                 to_jsonb(r)->'forecast_period_end' AS forecast_period_end, to_jsonb(r)->'target_scope' AS target_scope
          FROM llm_results r WHERE llm_run_id=?1 ORDER BY created_at DESC,id DESC
        ) result
        """, rs -> NativeQueries.text(rs.get(0)), run);
  }

  public Optional<String> findRecoveredArticle(UUID run) {
    return db.project("""
        SELECT row_to_json(article)::text FROM (
          SELECT a.id, a.title, a.published_at, a.updated_at, a.content_text
          FROM news_articles a JOIN llm_runs r ON r.news_article_id=a.id
          WHERE r.id=?1 AND r.task_code='NEWS_CONTENT_RECOVERY' AND r.status='SUCCESS'
            AND a.metadata->>'recovery_run_id'=r.id::text
        ) article
        """, rs -> NativeQueries.text(rs.get(0)), run).stream().findFirst();
  }

  public List<Map<String, Object>> findCachedResult(UUID article, String task, String inputHash) {
    return db.maps(
        "SELECT id,llm_run_id FROM llm_results WHERE news_article_id=?1 AND task_code=?2 AND input_hash=?3 AND is_current",
        article, task, inputHash);
  }

  public void expireRunningLeases(UUID article, String task) {
    db.update(
        """
        UPDATE llm_runs SET status='FAILED',error_message='RUN_LEASE_EXPIRED',finished_at=now()
        WHERE news_article_id=?1 AND task_code=?2 AND status='RUNNING' AND created_at < now()-interval '10 minutes'
        """,
        article, task);
  }

  public List<UUID> findActiveRuns(UUID article, String task) {
    return db.list(
        "SELECT id FROM llm_runs WHERE news_article_id=?1 AND task_code=?2 AND status IN ('RUNNING','PENDING_VALIDATION')",
        UUID.class, article, task);
  }

  public Integer countFailedAttempts(UUID article, String task, String inputHash) {
    return db.required(
        "SELECT count(*) FROM llm_runs WHERE news_article_id=?1 AND task_code=?2 AND input_hash=?3 AND status IN ('FAILED','REJECTED')",
        Integer.class, article, task, inputHash);
  }

  public void insertRunningRun(
      UUID run,
      String operation,
      String model,
      String version,
      String inputHash,
      String metadataJson,
      UUID templateId,
      String task,
      UUID article,
      String requestJson) {
    db.update(
        """
        INSERT INTO llm_runs(id,operation_type,provider,model_name,prompt_version,status,input_hash,request_metadata,
            response_metadata,created_at,prompt_template_id,task_code,news_article_id,request_payload)
        VALUES (?1,?2,'GEMINI',?3,?4,'RUNNING',?5,cast(?6 AS jsonb),'{}'::jsonb,now(),?7,?8,?9,cast(?10 AS jsonb))
        """,
        run, operation, model, version, inputHash, metadataJson, templateId, task, article, requestJson);
  }

  public boolean stageResponse(
      UUID run,
      String rawJson,
      String outputText,
      int httpStatus,
      Integer inputTokens,
      Integer outputTokens,
      int latency,
      String selectedModel,
      String readinessJson) {
    return db.update(
        """
        UPDATE llm_runs SET status='PENDING_VALIDATION',response_payload=cast(?1 AS jsonb),response_text=?2,http_status=?3,
            input_tokens=?4,output_tokens=?5,latency_ms=?6,model_name=coalesce(?7,model_name),validation_errors=cast(?8 AS jsonb)
        WHERE id=?9 AND status='RUNNING'
        """,
        rawJson, outputText, httpStatus, inputTokens, outputTokens, latency, selectedModel, readinessJson, run) == 1;
  }

  public String findStatusForUpdate(UUID run) {
    return db.required("SELECT status FROM llm_runs WHERE id=?1 FOR UPDATE", String.class, run);
  }

  public List<UUID> findCurrentResultIdsByRunId(UUID run) {
    return db.list("SELECT id FROM llm_results WHERE llm_run_id=?1 AND is_current", UUID.class, run);
  }

  public void lockNewsArticleForShare(UUID article) {
    db.maps("SELECT id FROM news_articles WHERE id=?1 FOR SHARE", article);
  }

  public boolean isTemplateActive(UUID templateId, String checksum) {
    return !db.list(
        "SELECT id FROM llm_prompt_templates WHERE id=?1 AND enabled AND checksum=?2",
        UUID.class, templateId, checksum).isEmpty();
  }

  public String findValidationPolicy(UUID run) {
    return db.required("SELECT request_metadata->>'validation_policy' FROM llm_runs WHERE id=?1", String.class, run);
  }

  public boolean isArticleRecoveryAssessmentPartial(UUID article) {
    return Boolean.TRUE.equals(
        db.required(
            "SELECT coalesce(metadata->>'recovery_assessment'='PARTIAL',false) FROM news_articles WHERE id=?1",
            Boolean.class, article));
  }

  public void updateRunFinished(
      UUID run,
      String status,
      String rawJson,
      String outputText,
      String errorsJson,
      int httpStatus,
      Integer inputTokens,
      Integer outputTokens,
      int latency,
      String errorMessage,
      String selectedModel,
      UUID validationRoundId) {
    db.update(
        """
        UPDATE llm_runs SET status=?1,response_payload=cast(?2 AS jsonb),response_text=?3,validation_errors=cast(?4 AS jsonb),
            http_status=?5,input_tokens=?6,output_tokens=?7,latency_ms=?8,finished_at=now(),error_message=?9,
            model_name=coalesce(?10,model_name),validation_round_id=?11 WHERE id=?12
        """,
        status, rawJson, outputText, errorsJson, httpStatus, inputTokens, outputTokens, latency, errorMessage,
        selectedModel, validationRoundId, run);
  }

  public void retireResults(UUID article, String task) {
    db.update("UPDATE llm_results SET is_current=false WHERE news_article_id=?1 AND task_code=?2 AND is_current", article, task);
  }

  public void insertResult(
      UUID result,
      UUID run,
      UUID templateId,
      String task,
      UUID article,
      String sourceHash,
      String inputHash,
      String schemaVersion,
      String overview,
      String outputJson,
      String qualityStatus,
      UUID validationRoundId,
      String validationPolicyHash) {
    db.update(
        """
        INSERT INTO llm_results(id,llm_run_id,prompt_template_id,task_code,source_domain,news_article_id,
            source_hash,input_hash,schema_version,overview,result_json,quality_status,validation_round_id,validation_policy_hash)
        VALUES (?1,?2,?3,?4,'NEWS',?5,?6,?7,?8,?9,cast(?10 AS jsonb),?11,?12,?13)
        """,
        result, run, templateId, task, article, sourceHash, inputHash, schemaVersion, overview, outputJson,
        qualityStatus, validationRoundId, validationPolicyHash);
  }

  public void failRun(UUID run, String category, int latency) {
    db.update("UPDATE llm_runs SET status='FAILED',finished_at=now(),error_message=?1,latency_ms=?2 WHERE id=?3 AND status='RUNNING'",
        category, latency, run);
  }

  public List<Map<String, Object>> findPassingResults(UUID article, String sourceHash) {
    return db.project(
        """
        SELECT r.id,r.task_code,r.result_json,r.quality_status,r.created_at,r.validation_policy_hash FROM llm_results r
        JOIN llm_prompt_templates t ON t.id=r.prompt_template_id AND t.enabled
        WHERE r.news_article_id=?1 AND r.is_current AND r.source_hash=?2 AND r.validation_round_id IS NOT NULL
            AND EXISTS (SELECT 1 FROM validation_results v WHERE v.llm_run_id=r.llm_run_id
                AND v.validation_round_id=r.validation_round_id)
            AND NOT EXISTS (SELECT 1 FROM validation_results v WHERE v.llm_run_id=r.llm_run_id
                AND v.validation_round_id=r.validation_round_id AND v.result_status='FAIL' AND v.severity IN ('ERROR','CRITICAL'))
        ORDER BY r.task_code
        """,
        rs -> {
          var row = new LinkedHashMap<String, Object>();
          row.put("id", NativeQueries.text(rs.get("id")));
          row.put("task_code", NativeQueries.text(rs.get("task_code")));
          row.put("result_json", NativeQueries.text(rs.get("result_json")));
          row.put("quality_status", NativeQueries.text(rs.get("quality_status")));
          row.put("created_at", NativeQueries.timestamp(rs.get("created_at")));
          row.put("validation_policy_hash", NativeQueries.text(rs.get("validation_policy_hash")));
          return row;
        }, article, sourceHash);
  }

  public String findTaskCode(UUID run) {
    return db.required("SELECT task_code FROM llm_runs WHERE id=?1", String.class, run);
  }

  public List<Map<String, Object>> findRunById(UUID run) {
    return db.maps("SELECT * FROM llm_runs WHERE id=?1", run);
  }

  public List<Map<String, Object>> findRunByIdForUpdate(UUID run) {
    return db.maps("SELECT * FROM llm_runs WHERE id=?1 FOR UPDATE", run);
  }

  public List<LlmPromptCatalog.Template> findTemplateById(UUID templateId, String task, LlmJson json) {
    return db.project(
        "SELECT * FROM llm_prompt_templates WHERE id=?1",
        rs -> new LlmPromptCatalog.Template(
            rs.get("id", UUID.class),
            task,
            NativeQueries.text(rs.get("version")),
            NativeQueries.text(rs.get("system_prompt")),
            json.read(NativeQueries.text(rs.get("request_schema"))),
            json.read(NativeQueries.text(rs.get("response_schema"))),
            NativeQueries.text(rs.get("checksum"))),
        templateId);
  }

  public boolean countActiveTemplate(UUID templateId, String checksum) {
    Integer count = db.required(
        "SELECT count(*) FROM llm_prompt_templates WHERE id=?1 AND enabled AND checksum=?2",
        Integer.class, templateId, checksum);
    return count != null && count == 1;
  }

  public void updateRunValidationRound(UUID run, UUID roundId) {
    db.update("UPDATE llm_runs SET validation_round_id=?1 WHERE id=?2", roundId, run);
  }

  public void updateResultOnSuccess(UUID run, UUID roundId, String policy, String inputHash) {
    db.update(
        "UPDATE llm_results SET validation_round_id=?1,validation_policy_hash=?2,input_hash=?3 WHERE llm_run_id=?4",
        roundId, policy, inputHash, run);
  }

  public void demoteResultAndFailRun(UUID run, String status, String errorsJson, String errorMessage) {
    db.update("UPDATE llm_results SET is_current=false WHERE llm_run_id=?1", run);
    db.update("UPDATE llm_runs SET status=?1,validation_errors=cast(?2 AS jsonb),error_message=?3 WHERE id=?4",
        status, errorsJson, errorMessage, run);
  }

  public Integer countExistingResultsForArticle(UUID run, UUID article, String task) {
    return db.required(
        "SELECT count(*) FROM llm_results WHERE llm_run_id=?1 OR (news_article_id=?2 AND task_code=?3 AND is_current)",
        Integer.class, run, article, task);
  }

  public void updateRunValidationSuccess(UUID run) {
    db.update("UPDATE llm_runs SET status='SUCCESS',validation_errors='[]'::jsonb,error_message=null WHERE id=?1", run);
  }

  public Optional<String> findRunJson(UUID run) {
    return db.project("SELECT row_to_json(r)::text FROM llm_runs r WHERE id=?1", rs -> NativeQueries.text(rs.get(0)), run)
        .stream().findFirst();
  }

  public List<String> findValidationResultsJson(UUID run) {
    return db.project(
        "SELECT row_to_json(v)::text FROM validation_results v WHERE llm_run_id=?1 ORDER BY checked_at,rule_code",
        rs -> NativeQueries.text(rs.get(0)), run);
  }

  public void appendAttempt(LlmJson json, UUID run, JsonNode request, LlmGateway.Attempt attempt) {
    appendAttempt(this.db, json, run, request, attempt);
  }

  public List<JsonNode> readAttempts(LlmJson json, UUID run) {
    return readAttempts(this.db, json, run);
  }

  public static void appendAttempt(
      NativeQueries db, LlmJson json, UUID run, JsonNode request, LlmGateway.Attempt attempt) {
    if (request == null || attempt.number() < 1 || attempt.latencyMs() < 0 || attempt.model() == null)
      throw new IllegalArgumentException("Invalid attempt audit");
    var entry = json.mapper().createObjectNode();
    entry.put("id", UUID.randomUUID().toString())
        .put("llm_run_id", run.toString())
        .put("attempt_no", attempt.number())
        .put("model_name", attempt.model())
        .put("http_status", attempt.httpStatus())
        .put("error_category", attempt.error())
        .put("response_body", attempt.rawBody())
        .put("response_text", attempt.outputText())
        .put("input_tokens", attempt.inputTokens())
        .put("output_tokens", attempt.outputTokens())
        .put("latency_ms", attempt.latencyMs())
        .put("created_at", java.time.Instant.now().toString());
    entry.set("request_payload", request);
    int updated = db.update(
        """
        UPDATE llm_runs SET attempts=attempts || jsonb_build_array(cast(?1 AS jsonb))
        WHERE id=?2 AND NOT EXISTS (
            SELECT 1 FROM jsonb_array_elements(attempts) a WHERE (a->>'attempt_no')::integer=?3)
        """,
        entry.toString(), run, attempt.number());
    if (updated != 1) throw new IllegalStateException("Run missing or duplicate attempt number: " + run);
  }

  public static List<JsonNode> readAttempts(NativeQueries db, LlmJson json, UUID run) {
    return db.project(
        """
        SELECT a::text FROM llm_runs r CROSS JOIN LATERAL jsonb_array_elements(r.attempts) a
        WHERE r.id=?1 ORDER BY (a->>'attempt_no')::integer
        """,
        rs -> json.read(NativeQueries.text(rs.get(0))), run);
  }
}
