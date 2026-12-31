package com.hethongdata.taichinh.service.llm;

import static com.hethongdata.taichinh.security.SecurityConfiguration.currentActor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.repository.jpa.llm.PromptTemplateJpaRepository;
import com.hethongdata.taichinh.service.admin.AdminChangeLog;
import com.hethongdata.taichinh.service.ingestion.ChecksumService;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PromptAdminService {
  private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(PromptAdminService.class);
  private final PromptTemplateJpaRepository repository;
  private final ObjectMapper json;
  private final ChecksumService hashes;
  private final AdminChangeLog changes;

  public PromptAdminService(PromptTemplateJpaRepository repository,
      ObjectMapper json,
      ChecksumService hashes,
      AdminChangeLog changes) {
    this.repository = repository;
    this.json = json;
    this.hashes = hashes;
    this.changes = changes;
  }

  public List<Map<String, Object>> prompts() {
    return repository.findAllSummary();
  }

  public JsonNode prompt(UUID id) {
    String raw = repository.findJsonById(id)
        .orElseThrow(() -> new IllegalArgumentException("Prompt not found"));
    try {
      return json.readTree(raw);
    } catch (Exception e) {
      throw new IllegalStateException("Invalid stored prompt");
    }
  }

  @Transactional
  public Map<String, Object> createPrompt(UUID basedOnId, String version, String prompt, String reason) {
    var base = prompt(basedOnId);
    String task = base.path("task_code").asText();
    repository.lockPrompt(task);
    UUID id = UUID.randomUUID();
    var resource = json.createObjectNode()
        .put("task_code", task)
        .put("version", version)
        .put("system_prompt", prompt);
    resource.set("request_schema", base.path("request_schema"));
    resource.set("response_schema", base.path("response_schema"));
    String checksum = hashes.sha256(new LlmJson(json).canonical(resource).toString());
    int n = repository.insertVersion(id, task, version, base.path("input_domain").asText(),
        base.path("description").asText(), prompt, base.path("request_schema").toString(),
        base.path("response_schema").toString(), checksum);
    if (n != 1) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Prompt version already exists; existing versions are immutable");
    }
    var created = Map.<String, Object>of("id", id, "version", version, "enabled", false, "checksum", checksum);
    changes.record("PROMPT_CREATE", "prompt:" + id, reason, Map.of("basedOnId", basedOnId), created);
    LOG.info("Admin {} created prompt version {}", currentActor(), id);
    return created;
  }

  @Transactional
  public Map<String, Object> setPromptEnabled(UUID id, boolean enabled, String reason) {
    String task = prompt(id).path("task_code").asText();
    repository.lockPrompt(task);
    boolean before = prompt(id).path("enabled").asBoolean();
    if (enabled) {
      repository.disableTaskPrompts(task);
    }
    repository.setEnabled(id, enabled);
    changes.record("PROMPT_ENABLE", "prompt:" + id, reason, Map.of("enabled", before),
        Map.of("taskCode", task, "enabled", enabled));
    LOG.info("Admin {} set prompt {} enabled={}", currentActor(), id, enabled);
    return Map.of("id", id, "enabled", enabled);
  }
}
