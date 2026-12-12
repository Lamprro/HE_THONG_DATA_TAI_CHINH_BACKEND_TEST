package com.hethongdata.taichinh.service.forecast;

import com.hethongdata.taichinh.repository.jpa.llm.PromptTemplateJpaRepository;
import com.hethongdata.taichinh.service.ingestion.ChecksumService;
import com.hethongdata.taichinh.service.llm.*;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ForecastPromptService {
  public static final String TASK = "FINANCIAL_SCENARIOS";
  private final PromptTemplateJpaRepository repository;
  private final LlmJson json;
  private final ChecksumService hashes;

  public ForecastPromptService(PromptTemplateJpaRepository repository, LlmJson json, ChecksumService hashes) {
    this.repository = repository;
    this.json = json;
    this.hashes = hashes;
  }

  @Transactional
  public int seed() {
    try (var stream = new ClassPathResource("llm/financial_scenarios.json").getInputStream()) {
      var t = json.mapper().readTree(stream);
      String sum = hashes.sha256(t.toString());
      repository.lockPrompt(TASK);
      var existing = repository.findChecksum(TASK, t.path("version").asText());
      if (existing.isPresent()) {
        if (!existing.get().equals(sum))
          throw new IllegalStateException("Immutable forecast template changed: increase version");
        return 0;
      }
      repository.disableTaskPrompts(TASK);
      return repository.insertActiveVersion(
          UUID.randomUUID(),
          TASK,
          t.path("version").asText(),
          "FINANCIAL",
          t.path("description").asText(),
          t.path("system_prompt").asText(),
          t.path("request_schema").toString(),
          t.path("response_schema").toString(),
          sum);
    } catch (java.io.IOException e) {
      throw new IllegalStateException("Cannot load forecast template", e);
    }
  }

  public LlmPromptCatalog.Template active() {
    var record = repository.findByEnabledTrueAndTaskCodeAndInputDomain(TASK, "FINANCIAL")
        .orElseThrow(() -> new IllegalArgumentException("Forecast template not seeded or disabled"));
    return new LlmPromptCatalog.Template(
        record.getId(),
        TASK,
        record.getVersion(),
        record.getSystemPrompt(),
        record.getRequestSchema(),
        record.getResponseSchema(),
        record.getChecksum());
  }

  @Transactional
  public com.hethongdata.taichinh.dto.forecast.ForecastDtos.TemplateState enabled(
      UUID id, boolean enabled) {
    repository.lockPrompt(TASK);
    if (!repository.existsByIdAndTaskCode(id, TASK)) {
      throw new IllegalArgumentException("Forecast template not found");
    }
    if (enabled) {
      repository.disableTaskPrompts(TASK);
    }
    repository.setEnabled(id, enabled);
    return new com.hethongdata.taichinh.dto.forecast.ForecastDtos.TemplateState(id, enabled);
  }

  public List<com.hethongdata.taichinh.dto.forecast.ForecastDtos.TemplateSummary> list() {
    return repository.findByTaskCodeOrderByCreatedAtDescIdAsc(TASK).stream()
        .map(r -> new com.hethongdata.taichinh.dto.forecast.ForecastDtos.TemplateSummary(
            r.getId(), r.getVersion(), r.isEnabled(), r.getChecksum(), r.getDescription()))
        .toList();
  }
}
