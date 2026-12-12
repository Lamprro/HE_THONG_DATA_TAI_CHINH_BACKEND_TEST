package com.hethongdata.taichinh.repository.jpa.news;

import com.hethongdata.taichinh.dto.news.NewsRecoveryDtos.Candidate;
import java.sql.Timestamp;
import java.util.*;
import com.hethongdata.taichinh.repository.jpa.NativeQueries;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

@Repository
public class NewsRecoveryJpaRepository {
  private final NativeQueries db;

  public NewsRecoveryJpaRepository(EntityManager entities) {
    this.db = new NativeQueries(entities);
  }

  public Optional<String> findArticleJson(UUID id) {
    return db
        .project(
            "SELECT"
                + " jsonb_build_object('id',id,'url',canonical_url,'title',title,'sapo',sapo,'content_text',content_text,'content_hash',content_hash,'author',author,'published_at',published_at,'updated_at',updated_at,'dedup_status',dedup_status,'is_deleted_source',is_deleted_source,'metadata',metadata)::text"
                + " FROM news_articles WHERE id=?1",
            r -> NativeQueries.text(r.get(0)),
            id)
        .stream()
        .findFirst();
  }

  public List<Candidate> findCandidates(int limit) {
    return db.project(
        """
        SELECT id,title,canonical_url,coalesce(length(content_text),0) FROM news_articles a
        WHERE dedup_status='UNIQUE' AND NOT is_deleted_source AND coalesce(length(content_text),0)<200
        AND NOT coalesce((metadata->>'is_test')::boolean,false) AND NOT coalesce((metadata->>'llm_excluded')::boolean,false)
        AND canonical_url !~* '(real-db-|localhost|example.com|/test/)'
        AND NOT EXISTS (SELECT 1 FROM llm_runs r WHERE r.news_article_id=a.id AND r.task_code='NEWS_CONTENT_RECOVERY'
          AND (r.status='PENDING_VALIDATION' OR r.status='RUNNING' AND r.created_at>now()-interval '15 minutes'
            OR r.status IN ('FAILED','REJECTED') AND r.created_at>now()-interval '1 hour'))
        AND (SELECT count(*) FROM llm_runs r WHERE r.news_article_id=a.id AND r.task_code='NEWS_CONTENT_RECOVERY'
          AND r.status IN ('FAILED','REJECTED') AND r.created_at>=a.updated_at)<3
        ORDER BY published_at DESC NULLS LAST,id LIMIT ?1
        """,
        r ->
            new Candidate(r.get(0, UUID.class), NativeQueries.text(r.get(1)), NativeQueries.text(r.get(2)), ((Number) r.get(3)).intValue()),
        Math.max(1, Math.min(50, limit)));
  }

  public void lockArticleForUpdate(UUID article) {
    db.maps("SELECT id FROM news_articles WHERE id=?1 FOR UPDATE", article);
  }

  public void lockArticleForShare(UUID article) {
    db.maps("SELECT id FROM news_articles WHERE id=?1 FOR SHARE", article);
  }

  public void expireRunningLeases(UUID article, String task) {
    db.update(
        "UPDATE llm_runs SET"
            + " status='FAILED',error_message='RECOVERY_LEASE_EXPIRED',finished_at=now() WHERE"
            + " news_article_id=?1 AND task_code=?2 AND status='RUNNING' AND"
            + " created_at<now()-interval '15 minutes'",
        article,
        task);
  }

  public List<UUID> findActiveRuns(UUID article, String task) {
    return db.list(
        "SELECT id FROM llm_runs WHERE news_article_id=?1 AND task_code=?2 AND status IN"
            + " ('RUNNING','PENDING_VALIDATION')",
        UUID.class,
        article,
        task);
  }

  public Integer countFailures(UUID article, String task, String inputHash) {
    return db.required(
        "SELECT count(*) FROM llm_runs WHERE news_article_id=?1 AND task_code=?2 AND input_hash=?3"
            + " AND status IN ('FAILED','REJECTED')",
        Integer.class,
        article,
        task,
        inputHash);
  }

  public void insertRun(
      UUID run,
      String model,
      String version,
      String inputHash,
      String metadataJson,
      UUID templateId,
      String task,
      UUID article) {
    db.update(
        "INSERT INTO"
            + " llm_runs(id,operation_type,provider,model_name,prompt_version,status,input_hash,request_metadata,response_metadata,created_at,prompt_template_id,task_code,news_article_id)"
            + " VALUES (?1,'NEWS_PARSE','GEMINI',?2,?3,'RUNNING',?4,cast(?5 AS jsonb),'{}'::jsonb,now(),?6,?7,?8)",
        run,
        model,
        version,
        inputHash,
        metadataJson,
        templateId,
        task,
        article);
  }

  public List<Map<String, Object>> findRunById(UUID id, String task) {
    return db.maps("SELECT * FROM llm_runs WHERE id=?1 AND task_code=?2", id, task);
  }

  public List<UUID> findPendingRunIds(String task, int limit) {
    return db.list(
        "SELECT id FROM llm_runs WHERE task_code=?1 AND status='PENDING_VALIDATION' ORDER BY"
            + " created_at,id LIMIT ?2",
        UUID.class,
        task,
        Math.max(1, Math.min(50, limit)));
  }

  public boolean checkpoint(UUID run, String requestJson, String metadataJson) {
    return db.update(
        "UPDATE llm_runs SET request_payload=cast(?1 AS jsonb),response_metadata=cast(?2 AS jsonb) WHERE id=?3 AND"
            + " status='RUNNING'",
        requestJson,
        metadataJson,
        run) == 1;
  }

  public void lockRunForUpdate(UUID id) {
    db.maps("SELECT id FROM llm_runs WHERE id=?1 FOR UPDATE", id);
  }

  public void stageResponse(
      UUID id,
      String outputJson,
      String rawBody,
      String metadataJson,
      String errorsJson,
      UUID round,
      int httpStatus,
      String modelName,
      int inputTokens,
      int outputTokens) {
    db.update(
        "UPDATE llm_runs SET"
            + " status='PENDING_VALIDATION',response_text=?1,response_payload=cast(?2 AS jsonb),response_metadata=cast(?3 AS jsonb),validation_errors=cast(?4 AS jsonb),validation_round_id=?5,http_status=?6,model_name=?7,input_tokens=?8,output_tokens=?9"
            + " WHERE id=?10",
        outputJson,
        rawBody,
        metadataJson,
        errorsJson,
        round,
        httpStatus,
        modelName,
        inputTokens,
        outputTokens,
        id);
  }

  public void updateTotals(UUID id) {
    db.update(
        """
        UPDATE llm_runs SET
          input_tokens=(SELECT CASE WHEN count(a->>'input_tokens')=0 THEN NULL
                        ELSE least(sum((a->>'input_tokens')::bigint),2147483647) END FROM jsonb_array_elements(attempts) a),
          output_tokens=(SELECT CASE WHEN count(a->>'output_tokens')=0 THEN NULL
                         ELSE least(sum((a->>'output_tokens')::bigint),2147483647) END FROM jsonb_array_elements(attempts) a),
          latency_ms=(SELECT least(coalesce(sum((a->>'latency_ms')::bigint),0),2147483647) FROM jsonb_array_elements(attempts) a)
        WHERE id=?1
        """,
        id);
  }

  public void failRun(UUID runId, String reason) {
    db.update(
        "UPDATE llm_runs SET status='FAILED',error_message=?1,finished_at=now() WHERE id=?2 AND"
            + " status='RUNNING'",
        reason,
        runId);
  }

  public void rejectRun(UUID id, String metaJson) {
    db.update(
        "UPDATE llm_runs SET"
            + " status='REJECTED',response_metadata=cast(?1 AS jsonb),finished_at=now(),error_message='ADMIN_REJECTED'"
            + " WHERE id=?2",
        metaJson,
        id);
  }

  public void updateValidationErrors(UUID id, String errorsJson, UUID round) {
    db.update(
        "UPDATE llm_runs SET validation_errors=cast(?1 AS jsonb),validation_round_id=?2 WHERE id=?3",
        errorsJson,
        round,
        id);
  }

  public void lockContentHash(String contentHash) {
    db.maps(
        "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?1,0))", "news-content:" + contentHash);
  }

  public boolean contentHashExists(String contentHash, UUID excludeArticleId) {
    return Boolean.TRUE.equals(
        db.required(
            "SELECT EXISTS(SELECT 1 FROM news_articles WHERE content_hash=?1 AND id<>?2)",
            Boolean.class,
            contentHash,
            excludeArticleId));
  }

  public void updateArticle(
      UUID articleId,
      String title,
      String sapo,
      String content,
      String contentHash,
      String author,
      Timestamp publishedAt,
      String metadataJson) {
    db.update(
        "UPDATE news_articles SET"
            + " title=?1,sapo=?2,content_text=?3,content_hash=?4,author=coalesce(?5,author),published_at=?6,metadata=cast(?7 AS jsonb),updated_at=now()"
            + " WHERE id=?8",
        title,
        sapo,
        content,
        contentHash,
        author,
        publishedAt,
        metadataJson,
        articleId);
  }

  public void retireCurrentResults(UUID articleId) {
    db.update(
        "UPDATE llm_results SET is_current=false WHERE news_article_id=?1 AND is_current",
        articleId);
  }

  public void approveRun(UUID id, String metaJson, UUID round) {
    db.update(
        "UPDATE llm_runs SET"
            + " status='SUCCESS',response_metadata=cast(?1 AS jsonb),validation_round_id=?2,validation_errors='[]'::jsonb,finished_at=now()"
            + " WHERE id=?3",
        metaJson,
        round,
        id);
  }

  public List<String> findValidationRulesJson() {
    return db.project(
        "SELECT"
            + " jsonb_build_object('id',id,'code',code,'executor',executor_key,'severity',severity,'config',rule_config)::text"
            + " FROM validation_rules WHERE data_domain='NEWS_RECOVERY' AND is_active ORDER BY"
            + " code",
        r -> NativeQueries.text(r.get(0)));
  }

  public void insertValidationResult(
      UUID id,
      long ruleId,
      String code,
      String severity,
      String resultStatus,
      String handlingStatus,
      UUID runId,
      UUID roundId,
      String ruleSnapshotJson,
      String observedValueJson,
      String message) {
    db.update(
        "INSERT INTO"
            + " validation_results(id,validation_rule_id,rule_code,severity,result_status,handling_status,checked_at,validation_target,llm_run_id,validation_round_id,rule_snapshot,observed_value,expected_value,message)"
            + " VALUES (?1,?2,?3,?4,?5,?6,now(),'LLM_OUTPUT',?7,?8,cast(?9 AS jsonb),?10,'PASS',?11)",
        id,
        ruleId,
        code,
        severity,
        resultStatus,
        handlingStatus,
        runId,
        roundId,
        ruleSnapshotJson,
        observedValueJson,
        message);
  }
}
