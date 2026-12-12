package com.hethongdata.taichinh.repository.jpa.forecast;

import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.repository.jpa.llm.LlmRunJpaRepository;
import com.hethongdata.taichinh.service.llm.LlmGateway;
import com.hethongdata.taichinh.service.llm.LlmJson;
import com.hethongdata.taichinh.service.llm.LlmPromptCatalog;
import java.time.LocalDate;
import java.util.*;
import com.hethongdata.taichinh.repository.jpa.NativeQueries;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

@Repository
public class ForecastRunJpaRepository {
  private final NativeQueries db;

  public ForecastRunJpaRepository(EntityManager entities) {
    this.db = new NativeQueries(entities);
  }

  public void lock(UUID security) {
    db.maps("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?1,0))", "forecast:" + security);
  }

  public List<Map<String, Object>> findCached(UUID securityId, String hash) {
    return db.maps(
        "SELECT id,llm_run_id,validation_round_id FROM llm_results WHERE source_domain='FINANCIAL' AND"
            + " security_id=?1 AND input_hash=?2 ORDER BY is_current DESC,created_at DESC LIMIT 1",
        securityId,
        hash);
  }

  public void expireRunning(UUID securityId) {
    db.update(
        "UPDATE llm_runs SET status='FAILED',finished_at=now(),error_message='RUN_LEASE_EXPIRED'"
            + " WHERE security_id=?1 AND news_article_id IS NULL AND status='RUNNING' AND"
            + " created_at<now()-interval '10 minutes'",
        securityId);
  }

  public List<UUID> findActiveRuns(UUID securityId) {
    return db.list(
        "SELECT id FROM llm_runs WHERE security_id=?1 AND news_article_id IS NULL AND status IN"
            + " ('RUNNING','PENDING_VALIDATION')",
        UUID.class,
        securityId);
  }

  public int countFailed(UUID securityId, String hash) {
    Integer count =
        db.required(
            "SELECT count(*) FROM llm_runs WHERE security_id=?1 AND input_hash=?2 AND status IN"
                + " ('FAILED','REJECTED')",
            Integer.class,
            securityId,
            hash);
    return count == null ? 0 : count;
  }

  public void insertRunning(
      UUID run,
      String model,
      String version,
      String hash,
      String metadataJson,
      UUID templateId,
      String task,
      UUID companyId,
      UUID securityId,
      String requestJson) {
    db.update(
        "INSERT INTO"
            + " llm_runs(id,operation_type,provider,model_name,prompt_version,status,input_hash,request_metadata,response_metadata,created_at,prompt_template_id,task_code,company_id,security_id,request_payload)"
            + " VALUES"
            + " (?1,'FINANCIAL_EXPLAIN','GEMINI',?2,?3,'RUNNING',?4,cast(?5 AS jsonb),'{}'::jsonb,now(),?6,?7,?8,?9,cast(?10 AS jsonb))",
        run,
        model,
        version,
        hash,
        metadataJson,
        templateId,
        task,
        companyId,
        securityId,
        requestJson);
  }

  public void appendAttempt(LlmJson json, UUID run, JsonNode request, LlmGateway.Attempt attempt) {
    LlmRunJpaRepository.appendAttempt(db, json, run, request, attempt);
  }

  public List<JsonNode> readAttempts(LlmJson json, UUID run) {
    return LlmRunJpaRepository.readAttempts(db, json, run);
  }

  public boolean stage(
      UUID run,
      String envelopeJson,
      String outputText,
      int httpStatus,
      Integer inputTokens,
      Integer outputTokens,
      int latency,
      String selectedModel) {
    return db.update(
            "UPDATE llm_runs SET"
                + " status='PENDING_VALIDATION',response_payload=cast(?1 AS jsonb),response_text=?2,http_status=?3,input_tokens=?4,output_tokens=?5,latency_ms=?6,model_name=coalesce(?7,model_name)"
                + " WHERE id=?8 AND status='RUNNING'",
            envelopeJson,
            outputText,
            httpStatus,
            inputTokens,
            outputTokens,
            latency,
            selectedModel,
            run)
        == 1;
  }

  public void fail(UUID run, String error) {
    db.update(
        "UPDATE llm_runs SET status='FAILED',finished_at=now(),error_message=?1 WHERE id=?2 AND"
            + " status='RUNNING'",
        error,
        run);
  }

  public List<Map<String, Object>> findForecastRunById(UUID run, String task) {
    return db.maps("SELECT * FROM llm_runs WHERE id=?1 AND task_code=?2", run, task);
  }

  public List<Map<String, Object>> findForecastRunByIdForUpdate(UUID run) {
    return db.maps("SELECT * FROM llm_runs WHERE id=?1 FOR UPDATE", run);
  }

  public List<LlmPromptCatalog.Template> findTemplateById(UUID templateId, String task, LlmJson json) {
    return db.project(
        "SELECT * FROM llm_prompt_templates WHERE id=?1",
        r ->
            new LlmPromptCatalog.Template(
                r.get("id", UUID.class),
                task,
                NativeQueries.text(r.get("version")),
                NativeQueries.text(r.get("system_prompt")),
                json.read(NativeQueries.text(r.get("request_schema"))),
                json.read(NativeQueries.text(r.get("response_schema"))),
                NativeQueries.text(r.get("checksum"))),
        templateId);
  }

  public boolean countActiveTemplate(UUID templateId, String checksum) {
    Integer count =
        db.required(
            "SELECT count(*) FROM llm_prompt_templates WHERE id=?1 AND enabled AND checksum=?2",
            Integer.class,
            templateId,
            checksum);
    return count != null && count == 1;
  }

  public List<UUID> findCurrentResultIds(UUID run) {
    return db.list(
        "SELECT id FROM llm_results WHERE llm_run_id=?1 AND is_current", UUID.class, run);
  }

  public void updatePendingValidationRun(
      UUID run,
      String status,
      UUID round,
      String errorsJson,
      String errorMessage) {
    db.update(
        "UPDATE llm_runs SET"
            + " status=?1,finished_at=now(),validation_round_id=?2,validation_errors=cast(?3 AS jsonb),error_message=?4"
            + " WHERE id=?5",
        status,
        round,
        errorsJson,
        errorMessage,
        run);
  }

  public void updateValidationRound(UUID run, UUID round) {
    db.update("UPDATE llm_runs SET validation_round_id=?1 WHERE id=?2", round, run);
  }

  public void demoteResultAndFailRun(UUID run, String status, String errorsJson, String errorMessage) {
    db.update("UPDATE llm_results SET is_current=false WHERE llm_run_id=?1", run);
    db.update(
        "UPDATE llm_runs SET status=?1,validation_errors=cast(?2 AS jsonb),error_message=?3 WHERE id=?4",
        status,
        errorsJson,
        errorMessage,
        run);
  }

  public void updateResultOnSuccess(
      UUID run,
      UUID round,
      String policy,
      String hash,
      String qualityStatus) {
    db.update(
        "UPDATE llm_results SET validation_round_id=?1,validation_policy_hash=?2,input_hash=?3,quality_status=?4 WHERE"
            + " llm_run_id=?5",
        round,
        policy,
        hash,
        qualityStatus,
        run);
  }

  public int countSupersededResults(
      UUID run,
      UUID security,
      String task,
      LocalDate periodEnd,
      String targetScope) {
    Integer count =
        db.required(
            "SELECT count(*) FROM llm_results WHERE llm_run_id=?1 OR (security_id=?2 AND"
                + " task_code=?3 AND forecast_period_end=?4 AND target_scope=?5 AND is_current)",
            Integer.class,
            run,
            security,
            task,
            periodEnd,
            targetScope);
    return count == null ? 0 : count;
  }

  public int countNewerCutoffResults(
      UUID security,
      String task,
      LocalDate periodEnd,
      String targetScope,
      LocalDate asOfDate) {
    Integer count =
        db.required(
            "SELECT count(*) FROM llm_results WHERE source_domain='FINANCIAL' AND security_id=?1"
                + " AND task_code=?2 AND forecast_period_end=?3 AND target_scope=?4 AND is_current AND as_of_date>?5",
            Integer.class,
            security,
            task,
            periodEnd,
            targetScope,
            asOfDate);
    return count == null ? 0 : count;
  }

  public void retireCurrentResults(
      UUID security,
      String task,
      LocalDate periodEnd,
      String targetScope) {
    db.update(
        "UPDATE llm_results SET is_current=false WHERE source_domain='FINANCIAL' AND security_id=?1"
            + " AND task_code=?2 AND forecast_period_end=?3 AND target_scope=?4 AND is_current",
        security,
        task,
        periodEnd,
        targetScope);
  }

  public void insertResult(
      UUID id,
      UUID run,
      UUID templateId,
      String task,
      UUID companyId,
      UUID securityId,
      LocalDate asOfDate,
      String sourceHash,
      String inputHash,
      String schemaVersion,
      String overview,
      String resultJson,
      String qualityStatus,
      UUID round,
      String policy,
      LocalDate periodStart,
      LocalDate periodEnd,
      String targetScope,
      boolean publish) {
    db.update(
        "INSERT INTO"
            + " llm_results(id,llm_run_id,prompt_template_id,task_code,source_domain,company_id,security_id,as_of_date,source_hash,input_hash,schema_version,overview,result_json,quality_status,validation_round_id,validation_policy_hash,forecast_period_start,forecast_period_end,target_scope,is_current)"
            + " VALUES (?1,?2,?3,?4,'FINANCIAL',?5,?6,?7,?8,?9,?10,?11,cast(?12 AS jsonb),?13,?14,?15,?16,?17,?18,?19)",
        id,
        run,
        templateId,
        task,
        companyId,
        securityId,
        asOfDate,
        sourceHash,
        inputHash,
        schemaVersion,
        overview,
        resultJson,
        qualityStatus,
        round,
        policy,
        periodStart,
        periodEnd,
        targetScope,
        publish);
  }

  public void updateRunSuccess(UUID run) {
    db.update(
        "UPDATE llm_runs SET status='SUCCESS',validation_errors='[]'::jsonb,error_message=null"
            + " WHERE id=?1",
        run);
  }

  public List<String> findValidationResultsJson(UUID runId) {
    return db.project(
        "SELECT row_to_json(v)::text FROM validation_results v WHERE llm_run_id=?1 ORDER BY"
            + " checked_at,rule_code",
        rs -> NativeQueries.text(rs.get(0)),
        runId);
  }

  public List<Map<String, Object>> findResults(
      UUID security,
      String policy,
      LocalDate periodEnd,
      int limit) {
    return db.maps(
        "SELECT r.* FROM llm_results r JOIN llm_prompt_templates t ON t.id=r.prompt_template_id"
            + " AND t.enabled WHERE r.source_domain='FINANCIAL' AND r.security_id=?1 AND"
            + " r.is_current AND r.validation_policy_hash=?2 AND r.validation_round_id IS NOT"
            + " NULL AND (cast(?3 AS date) IS NULL OR r.forecast_period_end=cast(?4 AS date)) ORDER BY r.as_of_date DESC,r.created_at DESC LIMIT ?5",
        security,
        policy,
        periodEnd,
        periodEnd,
        Math.max(1, Math.min(50, limit)));
  }

  public String findRequestMetadata(UUID run) {
    return db.required(
        "SELECT request_metadata::text FROM llm_runs WHERE id=?1", String.class, run);
  }

  public Optional<String> findRetryRequest(UUID run, String task) {
    return db.project("""
        SELECT (request_metadata->'forecast_request')::text FROM llm_runs
        WHERE id=?1 AND task_code=?2 AND status IN ('FAILED','REJECTED')
          AND jsonb_typeof(request_metadata->'forecast_request')='object'
        """, rs -> NativeQueries.text(rs.get(0)), run, task).stream().findFirst();
  }

  public List<UUID> findPendingRuns(String task, int limit) {
    return db.list(
        "SELECT id FROM llm_runs WHERE task_code=?1 AND status='PENDING_VALIDATION' ORDER BY"
            + " created_at LIMIT ?2",
        UUID.class,
        task,
        Math.max(1, Math.min(50, limit)));
  }

  public List<UUID> findRunsBySecurity(UUID security, String task, int limit) {
    return db.list(
        "SELECT id FROM llm_runs WHERE security_id=?1 AND task_code=?2 ORDER BY created_at DESC LIMIT"
            + " ?3",
        UUID.class,
        security,
        task,
        Math.max(1, Math.min(50, limit)));
  }
}
