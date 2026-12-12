package com.hethongdata.taichinh.repository.jpa.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.service.llm.LlmGateway;
import com.hethongdata.taichinh.service.llm.LlmJson;
import com.hethongdata.taichinh.service.llm.LlmPromptCatalog;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import com.hethongdata.taichinh.entity.llm.LlmRunEntity;
import org.springframework.data.repository.NoRepositoryBean;

@NoRepositoryBean
public interface RunAuditRepository extends JpaRepository<LlmRunEntity, UUID> {
  static java.time.Instant instant(Object value) {
    if (value instanceof java.time.OffsetDateTime time) return time.toInstant();
    if (value instanceof java.sql.Timestamp time) return time.toInstant();
    return (java.time.Instant) value;
  }

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET attempts=attempts || jsonb_build_array(cast(:entry AS jsonb))
      WHERE id=:run AND NOT EXISTS (
          SELECT 1 FROM jsonb_array_elements(attempts) a WHERE cast(a->>'attempt_no' as integer)=:number)
      """, nativeQuery = true)
  int appendEntry(@Param("entry") String entry, @Param("run") UUID run, @Param("number") int number);

  default void appendAttempt(LlmJson json, UUID run, JsonNode request, LlmGateway.Attempt attempt) {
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
    int updated = appendEntry(entry.toString(), run, attempt.number());
    if (updated != 1) throw new IllegalStateException("Run missing or duplicate attempt number: " + run);
  }

  @Query(value = """
      SELECT cast(a as text) FROM llm_runs r CROSS JOIN LATERAL jsonb_array_elements(r.attempts) a
      WHERE r.id=:run ORDER BY cast(a->>'attempt_no' as integer)
      """, nativeQuery = true)
  List<String> attemptEntries(@Param("run") UUID run);

  default List<JsonNode> readAttempts(LlmJson json, UUID run) {
    return attemptEntries(run).stream().map(json::read).toList();
  }

  @Query(value = """
      SELECT id,version,system_prompt,cast(request_schema as text),cast(response_schema as text),checksum FROM llm_prompt_templates WHERE id=:id
      """, nativeQuery = true)
  List<Object[]> templateRows(@Param("id") UUID id);

  default List<LlmPromptCatalog.Template> findTemplateById(UUID templateId, String task, LlmJson json) {
    return templateRows(templateId).stream().map(row -> new LlmPromptCatalog.Template(
        (UUID) row[0], task, (String) row[1], (String) row[2], json.read((String) row[3]),
        json.read((String) row[4]), (String) row[5])).toList();
  }

  @Query(value = """
      SELECT EXISTS(SELECT 1 FROM llm_prompt_templates WHERE id=:templateId AND enabled AND checksum=:checksum)
      """, nativeQuery = true)
  boolean countActiveTemplate(@Param("templateId") UUID templateId, @Param("checksum") String checksum);

  @Modifying
  @Query(value = """
      UPDATE llm_results SET is_current=false WHERE llm_run_id=:run
      """, nativeQuery = true)
  void demoteResults(@Param("run") UUID run);

  @Modifying
  @Query(value = """
      UPDATE llm_runs SET status=:status,validation_errors=cast(:errors AS jsonb),error_message=:message WHERE id=:run
      """, nativeQuery = true)
  void recordFailure(@Param("run") UUID run, @Param("status") String status,
      @Param("errors") String errors, @Param("message") String message);

  @Transactional
  default void demoteResultAndFailRun(UUID run, String status, String errorsJson, String errorMessage) {
    demoteResults(run);
    recordFailure(run, status, errorsJson, errorMessage);
  }
}
