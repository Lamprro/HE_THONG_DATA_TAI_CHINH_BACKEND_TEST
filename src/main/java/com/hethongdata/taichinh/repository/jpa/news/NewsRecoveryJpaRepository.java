package com.hethongdata.taichinh.repository.jpa.news;

import com.hethongdata.taichinh.dto.news.NewsRecoveryDtos.Candidate;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;
import com.hethongdata.taichinh.entity.NewsArticleEntity;

public interface NewsRecoveryJpaRepository extends JpaRepository<NewsArticleEntity, UUID> {
  @Query(value = """
      SELECT cast(jsonb_build_object('id',id,'url',canonical_url,'title',title,'sapo',sapo,'content_text',content_text,'content_hash',content_hash,'author',author,'published_at',published_at,'updated_at',updated_at,'dedup_status',dedup_status,'is_deleted_source',is_deleted_source,'metadata',metadata) as text) FROM news_articles WHERE id=:id
      """, nativeQuery = true)
  Optional<String> findArticleJson(@Param("id") UUID id);

  default List<Candidate> findCandidates(int limit) {
    return candidateRows(limit).stream().map(row -> new Candidate((UUID) row[0], (String) row[1],
        (String) row[2], ((Number) row[3]).intValue())).toList();
  }

  @Query(value = """
      SELECT id,title,canonical_url,coalesce(length(content_text),0) FROM news_articles a
      WHERE dedup_status='UNIQUE' AND NOT is_deleted_source AND coalesce(length(content_text),0)<200
      AND NOT coalesce(cast((metadata->>'is_test') as boolean),false) AND NOT coalesce(cast((metadata->>'llm_excluded') as boolean),false)
      AND canonical_url !~* '(real-db-|localhost|example.com|/test/)'
      AND NOT EXISTS (SELECT 1 FROM llm_runs r WHERE r.news_article_id=a.id AND r.task_code='NEWS_CONTENT_RECOVERY'
        AND (r.status='PENDING_VALIDATION' OR r.status='RUNNING' AND r.created_at>now()-interval '15 minutes'
          OR r.status IN ('FAILED','REJECTED') AND r.created_at>now()-interval '1 hour'))
      AND (SELECT count(*) FROM llm_runs r WHERE r.news_article_id=a.id AND r.task_code='NEWS_CONTENT_RECOVERY'
        AND r.status IN ('FAILED','REJECTED') AND r.created_at>=a.updated_at)<3
      ORDER BY published_at DESC NULLS LAST,id LIMIT greatest(1,least(50,:limit))
      """, nativeQuery = true)
  List<Object[]> candidateRows(@Param("limit") int limit);

  @Query(value = """
      SELECT id FROM news_articles WHERE id=:article FOR UPDATE
      """, nativeQuery = true)
  UUID lockArticleForUpdate(@Param("article") UUID article);

  @Query(value = """
      SELECT id FROM news_articles WHERE id=:article FOR SHARE
      """, nativeQuery = true)
  UUID lockArticleForShare(@Param("article") UUID article);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='FAILED',error_message='RECOVERY_LEASE_EXPIRED',finished_at=now() WHERE news_article_id=:article AND task_code=:task AND status='RUNNING' AND created_at<now()-interval '15 minutes'
      """, nativeQuery = true)
  void expireRunningLeases(@Param("article") UUID article, @Param("task") String task);

  @Query(value = """
      SELECT id FROM llm_runs WHERE news_article_id=:article AND task_code=:task AND status IN ('RUNNING','PENDING_VALIDATION')
      """, nativeQuery = true)
  List<UUID> findActiveRuns(@Param("article") UUID article, @Param("task") String task);

  @Query(value = """
      SELECT count(*) FROM llm_runs WHERE news_article_id=:article AND task_code=:task AND input_hash=:inputHash AND status IN ('FAILED','REJECTED')
      """, nativeQuery = true)
  Integer countFailures(@Param("article") UUID article,
      @Param("task") String task,
      @Param("inputHash") String inputHash);

  @Modifying
  @Query(value = """
      INSERT INTO llm_runs(id,operation_type,provider,model_name,prompt_version,status,input_hash,request_metadata,response_metadata,created_at,prompt_template_id,task_code,news_article_id) VALUES (:run,'NEWS_PARSE','GEMINI',:model,:version,'RUNNING',:inputHash,cast(:metadataJson AS jsonb),cast('{}' as jsonb),now(),:templateId,:task,:article)
      """, nativeQuery = true)
  void insertRun(@Param("run") UUID run,
      @Param("model") String model,
      @Param("version") String version,
      @Param("inputHash") String inputHash,
      @Param("metadataJson") String metadataJson,
      @Param("templateId") UUID templateId,
      @Param("task") String task,
      @Param("article") UUID article);

  @Query(value = """
      SELECT * FROM llm_runs WHERE id=:id AND task_code=:task
      """, nativeQuery = true)
  List<Map<String, Object>> findRunById(@Param("id") UUID id, @Param("task") String task);

  @Query(value = """
      SELECT id FROM llm_runs WHERE task_code=:task AND status='PENDING_VALIDATION' ORDER BY created_at,id LIMIT greatest(1,least(50,:limit))
      """, nativeQuery = true)
  List<UUID> findPendingRunIds(@Param("task") String task, @Param("limit") int limit);

  default boolean checkpoint(UUID run, String requestJson, String metadataJson) {
    return checkpointCount(run, requestJson, metadataJson) == 1;
  }

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET request_payload=cast(:requestJson AS jsonb),response_metadata=cast(:metadataJson AS jsonb) WHERE id=:run AND status='RUNNING'
      """, nativeQuery = true)
  int checkpointCount(@Param("run") UUID run,
      @Param("requestJson") String requestJson,
      @Param("metadataJson") String metadataJson);

  @Query(value = """
      SELECT id FROM llm_runs WHERE id=:id FOR UPDATE
      """, nativeQuery = true)
  UUID lockRunForUpdate(@Param("id") UUID id);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='PENDING_VALIDATION',response_text=:outputJson,response_payload=cast(:rawBody AS jsonb),response_metadata=cast(:metadataJson AS jsonb),validation_errors=cast(:errorsJson AS jsonb),validation_round_id=:round,http_status=:httpStatus,model_name=:modelName,input_tokens=:inputTokens,output_tokens=:outputTokens WHERE id=:id
      """, nativeQuery = true)
  void stageResponse(@Param("id") UUID id,
      @Param("outputJson") String outputJson,
      @Param("rawBody") String rawBody,
      @Param("metadataJson") String metadataJson,
      @Param("errorsJson") String errorsJson,
      @Param("round") UUID round,
      @Param("httpStatus") int httpStatus,
      @Param("modelName") String modelName,
      @Param("inputTokens") int inputTokens,
      @Param("outputTokens") int outputTokens);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET
        input_tokens=(SELECT CASE WHEN count(a->>'input_tokens')=0 THEN NULL
                      ELSE least(sum(cast((a->>'input_tokens') as bigint)),2147483647) END FROM jsonb_array_elements(attempts) a),
        output_tokens=(SELECT CASE WHEN count(a->>'output_tokens')=0 THEN NULL
                       ELSE least(sum(cast((a->>'output_tokens') as bigint)),2147483647) END FROM jsonb_array_elements(attempts) a),
        latency_ms=(SELECT least(coalesce(sum(cast((a->>'latency_ms') as bigint)),0),2147483647) FROM jsonb_array_elements(attempts) a)
      WHERE id=:id
      """, nativeQuery = true)
  void updateTotals(@Param("id") UUID id);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='FAILED',error_message=:reason,finished_at=now() WHERE id=:runId AND status='RUNNING'
      """, nativeQuery = true)
  void failRun(@Param("runId") UUID runId, @Param("reason") String reason);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='REJECTED',response_metadata=cast(:metaJson AS jsonb),finished_at=now(),error_message='ADMIN_REJECTED' WHERE id=:id
      """, nativeQuery = true)
  void rejectRun(@Param("id") UUID id, @Param("metaJson") String metaJson);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET validation_errors=cast(:errorsJson AS jsonb),validation_round_id=:round WHERE id=:id
      """, nativeQuery = true)
  void updateValidationErrors(@Param("id") UUID id,
      @Param("errorsJson") String errorsJson,
      @Param("round") UUID round);

  @Query(value = """
      SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(concat('news-content:',:contentHash),0))
      """, nativeQuery = true)
  Integer lockContentHash(@Param("contentHash") String contentHash);

  @Query(value = """
      SELECT EXISTS(SELECT 1 FROM news_articles WHERE content_hash=:contentHash AND id<>:excludeArticleId)
      """, nativeQuery = true)
  boolean contentHashExists(@Param("contentHash") String contentHash, @Param("excludeArticleId") UUID excludeArticleId);

  @Modifying
  @Query(value = """
      UPDATE news_articles SET title=:title,sapo=:sapo,content_text=:content,content_hash=:contentHash,author=coalesce(:author,author),published_at=:publishedAt,metadata=cast(:metadataJson AS jsonb),updated_at=now() WHERE id=:articleId
      """, nativeQuery = true)
  void updateArticle(@Param("articleId") UUID articleId,
      @Param("title") String title,
      @Param("sapo") String sapo,
      @Param("content") String content,
      @Param("contentHash") String contentHash,
      @Param("author") String author,
      @Param("publishedAt") Timestamp publishedAt,
      @Param("metadataJson") String metadataJson);

  @Modifying
  @Query(value = """
      UPDATE llm_results SET is_current=false WHERE news_article_id=:articleId AND is_current
      """, nativeQuery = true)
  void retireCurrentResults(@Param("articleId") UUID articleId);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status='SUCCESS',response_metadata=cast(:metaJson AS jsonb),validation_round_id=:round,validation_errors=cast('[]' as jsonb),finished_at=now() WHERE id=:id
      """, nativeQuery = true)
  void approveRun(@Param("id") UUID id,
      @Param("metaJson") String metaJson,
      @Param("round") UUID round);

  @Query(value = """
      SELECT cast(jsonb_build_object('id',id,'code',code,'executor',executor_key,'severity',severity,'config',rule_config) as text) FROM validation_rules WHERE data_domain='NEWS_RECOVERY' AND is_active ORDER BY code
      """, nativeQuery = true)
  List<String> findValidationRulesJson();

  @Modifying
  @Query(value = """
      INSERT INTO validation_results(id,validation_rule_id,rule_code,severity,result_status,handling_status,checked_at,validation_target,llm_run_id,validation_round_id,rule_snapshot,observed_value,expected_value,message) VALUES (:id,:ruleId,:code,:severity,:resultStatus,:handlingStatus,now(),'LLM_OUTPUT',:runId,:roundId,cast(:ruleSnapshotJson AS jsonb),:observedValueJson,'PASS',:message)
      """, nativeQuery = true)
  void insertValidationResult(@Param("id") UUID id,
      @Param("ruleId") long ruleId,
      @Param("code") String code,
      @Param("severity") String severity,
      @Param("resultStatus") String resultStatus,
      @Param("handlingStatus") String handlingStatus,
      @Param("runId") UUID runId,
      @Param("roundId") UUID roundId,
      @Param("ruleSnapshotJson") String ruleSnapshotJson,
      @Param("observedValueJson") String observedValueJson,
      @Param("message") String message);
}
