package com.hethongdata.taichinh.controller.admin;

import com.hethongdata.taichinh.service.admin.AdminConsoleReadService;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/records")
public class AdminRecordsController {
  private final AdminConsoleReadService reads;

  public AdminRecordsController(AdminConsoleReadService reads) {
    this.reads = reads;
  }

  @GetMapping("/ingestion-runs")
  public Map<String, Object> browseIngestionRuns(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "ingestion_job_id", required = false) UUID ingestionJobId,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId,
      @RequestParam(name = "status", required = false) String status) {
    return reads.browseIngestionRuns(page, size, search, id, ingestionJobId, dataSourceId, status);
  }

  @GetMapping("/raw-payloads")
  public Map<String, Object> browseRawPayloads(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "security_id", required = false) UUID securityId,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId,
      @RequestParam(name = "ingestion_run_id", required = false) UUID ingestionRunId) {
    return reads.browseRawPayloads(page, size, search, id, securityId, dataSourceId, ingestionRunId);
  }

  @GetMapping("/validation-results")
  public Map<String, Object> browseValidationResults(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "raw_payload_id", required = false) UUID rawPayloadId,
      @RequestParam(name = "validation_target", required = false) String validationTarget,
      @RequestParam(name = "llm_run_id", required = false) UUID llmRunId,
      @RequestParam(name = "rule_code", required = false) String ruleCode,
      @RequestParam(name = "severity", required = false) String severity,
      @RequestParam(name = "handling_status", required = false) String handlingStatus,
      @RequestParam(name = "result_status", required = false) String resultStatus,
      @RequestParam(name = "ingestion_run_id", required = false) UUID ingestionRunId,
      @RequestParam(name = "status", required = false) String status) {
    return reads.browseValidationResults(page, size, search, id, rawPayloadId, validationTarget, llmRunId,
        ruleCode, severity, handlingStatus, resultStatus, ingestionRunId, status);
  }

  @GetMapping("/validation-rules")
  public Map<String, Object> browseValidationRules(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) Long id,
      @RequestParam(name = "is_active", required = false) Boolean isActive,
      @RequestParam(name = "data_domain", required = false) String dataDomain,
      @RequestParam(name = "severity", required = false) String severity) {
    return reads.browseValidationRules(page, size, search, id, isActive, dataDomain, severity);
  }

  @GetMapping("/data-versions")
  public Map<String, Object> browseDataVersions(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "data_domain", required = false) String dataDomain,
      @RequestParam(name = "ingestion_run_id", required = false) UUID ingestionRunId,
      @RequestParam(name = "status", required = false) String status) {
    return reads.browseDataVersions(page, size, search, id, dataDomain, ingestionRunId, status);
  }

  @GetMapping("/market-prices")
  public Map<String, Object> browseMarketPrices(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) Long id,
      @RequestParam(name = "raw_payload_id", required = false) UUID rawPayloadId,
      @RequestParam(name = "data_version_id", required = false) UUID dataVersionId,
      @RequestParam(name = "is_canonical", required = false) Boolean isCanonical,
      @RequestParam(name = "security_id", required = false) UUID securityId,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId,
      @RequestParam(name = "interval_code", required = false) String intervalCode) {
    return reads.browseMarketPrices(page, size, search, id, rawPayloadId, dataVersionId, isCanonical,
        securityId, dataSourceId, intervalCode);
  }

  @GetMapping("/financial-statements")
  public Map<String, Object> browseFinancialStatements(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "raw_payload_id", required = false) UUID rawPayloadId,
      @RequestParam(name = "data_version_id", required = false) UUID dataVersionId,
      @RequestParam(name = "is_canonical", required = false) Boolean isCanonical,
      @RequestParam(name = "is_current", required = false) Boolean isCurrent,
      @RequestParam(name = "security_id", required = false) UUID securityId,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId,
      @RequestParam(name = "report_scope", required = false) String reportScope) {
    return reads.browseFinancialStatements(page, size, search, id, rawPayloadId, dataVersionId,
        isCanonical, isCurrent, securityId, dataSourceId, reportScope);
  }

  @GetMapping("/financial-statement-items")
  public Map<String, Object> browseFinancialStatementItems(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id) {
    return reads.browseFinancialStatementItems(page, size, search, id);
  }

  @GetMapping("/financial-periods")
  public Map<String, Object> browseFinancialPeriods(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id) {
    return reads.browseFinancialPeriods(page, size, search, id);
  }

  @GetMapping("/financial-metrics")
  public Map<String, Object> browseFinancialMetrics(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "raw_payload_id", required = false) UUID rawPayloadId,
      @RequestParam(name = "data_version_id", required = false) UUID dataVersionId,
      @RequestParam(name = "is_canonical", required = false) Boolean isCanonical,
      @RequestParam(name = "security_id", required = false) UUID securityId,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId) {
    return reads.browseFinancialMetrics(page, size, search, id, rawPayloadId, dataVersionId, isCanonical,
        securityId, dataSourceId);
  }

  @GetMapping("/metric-definitions")
  public Map<String, Object> browseMetricDefinitions(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) Long id) {
    return reads.browseMetricDefinitions(page, size, search, id);
  }

  @GetMapping("/market-indices")
  public Map<String, Object> browseMarketIndices(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "is_active", required = false) Boolean isActive) {
    return reads.browseMarketIndices(page, size, search, id, isActive);
  }

  @GetMapping("/index-prices")
  public Map<String, Object> browseIndexPrices(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) Long id,
      @RequestParam(name = "raw_payload_id", required = false) UUID rawPayloadId,
      @RequestParam(name = "data_version_id", required = false) UUID dataVersionId,
      @RequestParam(name = "is_canonical", required = false) Boolean isCanonical,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId,
      @RequestParam(name = "interval_code", required = false) String intervalCode) {
    return reads.browseIndexPrices(page, size, search, id, rawPayloadId, dataVersionId, isCanonical,
        dataSourceId, intervalCode);
  }

  @GetMapping("/security-index-memberships")
  public Map<String, Object> browseSecurityIndexMemberships(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "security_id", required = false) UUID securityId) {
    return reads.browseSecurityIndexMemberships(page, size, search, id, securityId);
  }

  @GetMapping("/macro-series")
  public Map<String, Object> browseMacroSeries(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "is_active", required = false) Boolean isActive,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId) {
    return reads.browseMacroSeries(page, size, search, id, isActive, dataSourceId);
  }

  @GetMapping("/macro-observations")
  public Map<String, Object> browseMacroObservations(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) Long id,
      @RequestParam(name = "raw_payload_id", required = false) UUID rawPayloadId,
      @RequestParam(name = "data_version_id", required = false) UUID dataVersionId) {
    return reads.browseMacroObservations(page, size, search, id, rawPayloadId, dataVersionId);
  }

  @GetMapping("/news-articles")
  public Map<String, Object> browseNewsArticles(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "raw_payload_id", required = false) UUID rawPayloadId,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId) {
    return reads.browseNewsArticles(page, size, search, id, rawPayloadId, dataSourceId);
  }

  @GetMapping("/llm-runs")
  public Map<String, Object> browseLlmRuns(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "security_id", required = false) UUID securityId,
      @RequestParam(name = "status", required = false) String status) {
    return reads.browseLlmRuns(page, size, search, id, securityId, status);
  }

  @GetMapping("/llm-run-attempts")
  public Map<String, Object> browseLlmRunAttempts(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) String id) {
    return reads.browseLlmRunAttempts(page, size, search, id);
  }

  @GetMapping("/llm-validation-rounds")
  public Map<String, Object> browseLlmValidationRounds(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) String id) {
    return reads.browseLlmValidationRounds(page, size, search, id);
  }

  @GetMapping("/llm-results")
  public Map<String, Object> browseLlmResults(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "llm_run_id", required = false) UUID llmRunId,
      @RequestParam(name = "is_current", required = false) Boolean isCurrent,
      @RequestParam(name = "security_id", required = false) UUID securityId) {
    return reads.browseLlmResults(page, size, search, id, llmRunId, isCurrent, securityId);
  }

  @GetMapping("/llm-prompt-templates")
  public Map<String, Object> browseLlmPromptTemplates(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id) {
    return reads.browseLlmPromptTemplates(page, size, search, id);
  }

  @GetMapping("/security-foreign-observations")
  public Map<String, Object> browseSecurityForeignObservations(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "raw_payload_id", required = false) UUID rawPayloadId,
      @RequestParam(name = "data_version_id", required = false) UUID dataVersionId,
      @RequestParam(name = "is_canonical", required = false) Boolean isCanonical,
      @RequestParam(name = "security_id", required = false) UUID securityId,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId) {
    return reads.browseSecurityForeignObservations(page, size, search, id, rawPayloadId, dataVersionId,
        isCanonical, securityId, dataSourceId);
  }

  @GetMapping("/security-reference-observations")
  public Map<String, Object> browseSecurityReferenceObservations(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "raw_payload_id", required = false) UUID rawPayloadId,
      @RequestParam(name = "data_version_id", required = false) UUID dataVersionId,
      @RequestParam(name = "security_id", required = false) UUID securityId,
      @RequestParam(name = "data_source_id", required = false) Long dataSourceId) {
    return reads.browseSecurityReferenceObservations(page, size, search, id, rawPayloadId, dataVersionId,
        securityId, dataSourceId);
  }

  @GetMapping("/admin-commands")
  public Map<String, Object> browseAdminCommands(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size,
      @RequestParam(defaultValue = "") String search,
      @RequestParam(name = "id", required = false) UUID id,
      @RequestParam(name = "action", required = false) String action,
      @RequestParam(name = "parent_command_id", required = false) UUID parentCommandId,
      @RequestParam(name = "status", required = false) String status) {
    return reads.browseAdminCommands(page, size, search, id, action, parentCommandId, status);
  }
}
