package com.hethongdata.taichinh.service.admin;

import com.hethongdata.taichinh.dto.admin.AdminJson;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.*;
import com.hethongdata.taichinh.repository.jpa.account.AccountJpaRepository;
import com.hethongdata.taichinh.repository.jpa.validation.ValidationResultJpaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.hethongdata.taichinh.repository.jpa.admin.AdminConsoleQueryRepository;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

/** Bounded, read-only browsing. Identifiers come exclusively from the server allowlist/catalog. */
@Service
public class AdminConsoleReadService {
  public static final List<String> TABLES = List.of("ingestion_runs", "raw_payloads", "validation_results",
      "validation_rules", "data_versions", "market_prices", "financial_statements", "financial_statement_items",
      "financial_periods", "financial_metrics", "metric_definitions", "market_indices", "index_prices",
      "security_index_memberships", "macro_series", "macro_observations", "news_articles", "llm_runs",
      "llm_run_attempts", "llm_validation_rounds", "llm_results", "llm_prompt_templates",
      "security_foreign_observations", "security_reference_observations",
      "admin_commands");
  private static final Set<String> OMIT = Set.of("body", "payload", "raw_text", "payload_json", "request_headers", "response_headers",
      "response_snapshot", "response_text", "request_body");
  private static final Map<String, List<String>> FILTERS = Map.ofEntries(
      Map.entry("ingestion_runs", List.of("id", "ingestion_job_id", "data_source_id")),
      Map.entry("raw_payloads", List.of("id", "security_id", "data_source_id", "ingestion_run_id")),
      Map.entry("validation_results", List.of("id", "raw_payload_id", "validation_target", "llm_run_id",
        "rule_code", "severity", "handling_status", "result_status", "ingestion_run_id")),
      Map.entry("validation_rules", List.of("id", "is_active", "data_domain", "severity")),
      Map.entry("data_versions", List.of("id", "data_domain", "ingestion_run_id")),
      Map.entry("market_prices", List.of("id", "raw_payload_id", "data_version_id", "is_canonical",
        "security_id", "data_source_id", "interval_code")),
      Map.entry("financial_statements", List.of("id", "raw_payload_id", "data_version_id", "is_canonical",
        "is_current", "security_id", "data_source_id", "report_scope")),
      Map.entry("financial_statement_items", List.of("id")),
      Map.entry("financial_periods", List.of("id")),
      Map.entry("financial_metrics", List.of("id", "raw_payload_id", "data_version_id", "is_canonical",
        "security_id", "data_source_id")),
      Map.entry("metric_definitions", List.of("id")),
      Map.entry("market_indices", List.of("id", "is_active")),
      Map.entry("index_prices", List.of("id", "raw_payload_id", "data_version_id", "is_canonical",
        "data_source_id", "interval_code")),
      Map.entry("security_index_memberships", List.of("id", "security_id")),
      Map.entry("macro_series", List.of("id", "is_active", "data_source_id")),
      Map.entry("macro_observations", List.of("id", "raw_payload_id", "data_version_id")),
      Map.entry("news_articles", List.of("id", "raw_payload_id", "data_source_id")),
      Map.entry("llm_runs", List.of("id", "security_id")),
      Map.entry("llm_run_attempts", List.of("id")),
      Map.entry("llm_validation_rounds", List.of("id")),
      Map.entry("llm_results", List.of("id", "llm_run_id", "is_current", "security_id")),
      Map.entry("llm_prompt_templates", List.of("id")),
      Map.entry("security_foreign_observations", List.of("id", "raw_payload_id", "data_version_id",
        "is_canonical", "security_id", "data_source_id")),
      Map.entry("security_reference_observations", List.of("id", "raw_payload_id", "data_version_id",
        "security_id", "data_source_id")),
      Map.entry("admin_commands", List.of("id", "action", "parent_command_id")));
  private static final Map<String, String> DOMAIN_OUTPUT_TABLES = Map.of(
      "MARKET_PRICE", "market_prices",
      "MARKET_INDEX", "index_prices",
      "INDEX_PRICE", "index_prices",
      "FINANCIAL_STATEMENT", "financial_statements",
      "FINANCIAL_METRIC", "financial_metrics",
      "MACRO", "macro_observations",
      "MARKET_FOREIGN", "security_foreign_observations",
      "SECURITY_REFERENCE", "security_reference_observations",
      "NEWS", "news_articles",
      "NEWS_DATA", "news_articles");
  private final AdminConsoleQueryRepository repository;
  private final ValidationResultJpaRepository validation;
  private final AccountJpaRepository accounts;
  private final ObjectMapper json;

  public AdminConsoleReadService(AdminConsoleQueryRepository repository, ValidationResultJpaRepository validation,
      AccountJpaRepository accounts, ObjectMapper json) {
    this.repository = repository;
    this.validation = validation;
    this.accounts = accounts;
    this.json = json.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
  }
  /** Whole-database counts for the overview; never a sample of recent rows. */
  public Summary summary() {
    var jobs = repository.jobCounts().stream().map(JobCount::from).toList();
    var versions = repository.versionCounts().stream()
        .map(VersionCount::from).toList();
    var validation = repository.validationCounts().stream()
        .map(ValidationCount::from).toList();
    return new Summary(jobs, statusCounts(repository.commandCounts()), statusCounts(repository.runCounts()), versions, validation);
  }

  private List<StatusCount> statusCounts(List<Object[]> rows) {
    return rows.stream().map(StatusCount::from).toList();
  }

  public List<NewsCandidate> articleTitles(List<UUID> ids) {
    if (ids.isEmpty()) return List.of();
    return repository.articleTitles(ids).stream().map(NewsCandidate::from)
        .sorted(Comparator.comparingInt(row -> ids.indexOf(row.articleId()))).toList();
  }

  public List<IssueReview> issueReviews(UUID id) {
    var result = validation.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    if (result.getResolutionNote() == null) return List.of();
    String principal = result.getResolvedByUserId() == null ? null : accounts.findByUserId(result.getResolvedByUserId())
        .map(account -> account.getUsername()).orElse(null);
    return List.of(IssueReview.from(result, principal));
  }

  @Transactional
  public ReviewReceipt reviewIssue(UUID id, String note, String username) {
    if (note == null || note.isBlank() || note.length() > 2000) {
      throw new IllegalArgumentException("A reason (1..2000) is required");
    }
    UUID userId = requireAdminUserId(username);
    var result = validation.findForReview(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    result.recordReview(userId, note);
    return new ReviewReceipt(id, id, false);
  }

  public UUID requireAdminUserId(String username) {
    var account = accounts.findTop2ByUsername(username);
    if (account.size() != 1 || account.getFirst().getUserId() == null) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin account has no unique user profile");
    }
    return account.getFirst().getUserId();
  }

  public boolean databaseUp() {
    return repository.databaseUp();
  }
  public List<Map<String, Object>> tables() {
    Map<String, List<String>> catalog = new HashMap<>();
    for (var row : repository.catalogColumns(TABLES)) {
      catalog.computeIfAbsent((String) row[0], key -> new ArrayList<>()).add((String) row[1]);
    }
    return TABLES.stream().map(name -> {
      var columns = catalog.getOrDefault(name, List.of());
      var filters = FILTERS.get(name).stream().filter(columns::contains).toList();
      return Map.<String, Object>of("name", name, "available", !columns.isEmpty(), "columns", columns,
          "exactFilters", filters, "omittedColumns", OMIT);
    }).toList();
  }
  private List<String> columns(String name) {
    return repository.columns(name);
  }
  private record Lookup(List<String> visible, List<String> searchable, PageRequest page, String search) {}

  private Lookup lookup(String table, int page, int size, String search) {
    var request = HistoryPage.request(page, size, search);
    var visible = columns(table).stream().filter(c -> !OMIT.contains(c) && !AdminJson.sensitive(c)).toList();
    if (visible.isEmpty()) throw new IllegalArgumentException("Dataset is not installed on this deployment");
    var searchable = search.isBlank() ? List.<String>of() : repository.searchableColumns(table, visible);
    return new Lookup(visible, searchable.isEmpty() ? List.of("") : searchable, request, search.isBlank() ? "" : search);
  }

  private Map<String, Object> rows(Page<String> result) {
    return Map.of("rows", result.getContent().stream().map(this::decode).toList(),
        "total", result.getTotalElements(), "page", result.getNumber(), "size", result.getSize());
  }

  private String exact(String value) {
    if (value == null || value.isBlank()) return null;
    if (value.length() > 200) throw new IllegalArgumentException("Exact filter is limited to 200 characters");
    return value;
  }

  private String statuses(String status) {
    if (exact(status) == null) return "";
    var values = Arrays.stream(status.split(",")).map(String::trim).filter(v -> !v.isEmpty()).toList();
    if (values.isEmpty()) throw new IllegalArgumentException("Invalid status");
    return String.join(",", values);
  }

  public Map<String, Object> browseIngestionRuns(int page, int size, String search, UUID id,
        UUID ingestionJobId, Long dataSourceId, String status) {
    var q = lookup("ingestion_runs", page, size, search);
    return rows(repository.browseIngestionRuns(q.visible(), id, ingestionJobId, dataSourceId,
        statuses(status), q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseRawPayloads(int page, int size, String search, UUID id, UUID securityId,
        Long dataSourceId, UUID ingestionRunId) {
    var q = lookup("raw_payloads", page, size, search);
    return rows(repository.browseRawPayloads(q.visible(), id, securityId, dataSourceId, ingestionRunId,
        q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseValidationResults(int page, int size, String search, UUID id,
        UUID rawPayloadId, String validationTarget, UUID llmRunId, String ruleCode, String severity,
        String handlingStatus, String resultStatus, UUID ingestionRunId, String status) {
    var q = lookup("validation_results", page, size, search);
    return rows(repository.browseValidationResults(q.visible(), id, rawPayloadId, exact(validationTarget),
        llmRunId, exact(ruleCode), exact(severity), exact(handlingStatus), exact(resultStatus),
        ingestionRunId, statuses(status), q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseValidationRules(int page, int size, String search, Long id,
        Boolean isActive, String dataDomain, String severity) {
    var q = lookup("validation_rules", page, size, search);
    return rows(repository.browseValidationRules(q.visible(), id, isActive, exact(dataDomain),
        exact(severity), q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseDataVersions(int page, int size, String search, UUID id,
        String dataDomain, UUID ingestionRunId, String status) {
    var q = lookup("data_versions", page, size, search);
    return rows(repository.browseDataVersions(q.visible(), id, exact(dataDomain), ingestionRunId,
        statuses(status), q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseMarketPrices(int page, int size, String search, Long id,
        UUID rawPayloadId, UUID dataVersionId, Boolean isCanonical, UUID securityId, Long dataSourceId,
        String intervalCode) {
    var q = lookup("market_prices", page, size, search);
    return rows(repository.browseMarketPrices(q.visible(), id, rawPayloadId, dataVersionId, isCanonical,
        securityId, dataSourceId, exact(intervalCode), q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseFinancialStatements(int page, int size, String search, UUID id,
        UUID rawPayloadId, UUID dataVersionId, Boolean isCanonical, Boolean isCurrent, UUID securityId,
        Long dataSourceId, String reportScope) {
    var q = lookup("financial_statements", page, size, search);
    return rows(repository.browseFinancialStatements(q.visible(), id, rawPayloadId, dataVersionId,
        isCanonical, isCurrent, securityId, dataSourceId, exact(reportScope), q.search(), q.searchable(),
        q.page()));
  }

  public Map<String, Object> browseFinancialStatementItems(int page, int size, String search, UUID id) {
    var q = lookup("financial_statement_items", page, size, search);
    return rows(repository.browseFinancialStatementItems(q.visible(), id, q.search(), q.searchable(),
        q.page()));
  }

  public Map<String, Object> browseFinancialPeriods(int page, int size, String search, UUID id) {
    var q = lookup("financial_periods", page, size, search);
    return rows(repository.browseFinancialPeriods(q.visible(), id, q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseFinancialMetrics(int page, int size, String search, UUID id,
        UUID rawPayloadId, UUID dataVersionId, Boolean isCanonical, UUID securityId, Long dataSourceId) {
    var q = lookup("financial_metrics", page, size, search);
    return rows(repository.browseFinancialMetrics(q.visible(), id, rawPayloadId, dataVersionId,
        isCanonical, securityId, dataSourceId, q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseMetricDefinitions(int page, int size, String search, Long id) {
    var q = lookup("metric_definitions", page, size, search);
    return rows(repository.browseMetricDefinitions(q.visible(), id, q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseMarketIndices(int page, int size, String search, UUID id,
        Boolean isActive) {
    var q = lookup("market_indices", page, size, search);
    return rows(repository.browseMarketIndices(q.visible(), id, isActive, q.search(), q.searchable(),
        q.page()));
  }

  public Map<String, Object> browseIndexPrices(int page, int size, String search, Long id,
        UUID rawPayloadId, UUID dataVersionId, Boolean isCanonical, Long dataSourceId, String intervalCode) {
    var q = lookup("index_prices", page, size, search);
    return rows(repository.browseIndexPrices(q.visible(), id, rawPayloadId, dataVersionId, isCanonical,
        dataSourceId, exact(intervalCode), q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseSecurityIndexMemberships(int page, int size, String search, UUID id,
        UUID securityId) {
    var q = lookup("security_index_memberships", page, size, search);
    return rows(repository.browseSecurityIndexMemberships(q.visible(), id, securityId, q.search(),
        q.searchable(), q.page()));
  }

  public Map<String, Object> browseMacroSeries(int page, int size, String search, UUID id,
        Boolean isActive, Long dataSourceId) {
    var q = lookup("macro_series", page, size, search);
    return rows(repository.browseMacroSeries(q.visible(), id, isActive, dataSourceId, q.search(),
        q.searchable(), q.page()));
  }

  public Map<String, Object> browseMacroObservations(int page, int size, String search, Long id,
        UUID rawPayloadId, UUID dataVersionId) {
    var q = lookup("macro_observations", page, size, search);
    return rows(repository.browseMacroObservations(q.visible(), id, rawPayloadId, dataVersionId,
        q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseNewsArticles(int page, int size, String search, UUID id,
        UUID rawPayloadId, Long dataSourceId) {
    var q = lookup("news_articles", page, size, search);
    return rows(repository.browseNewsArticles(q.visible(), id, rawPayloadId, dataSourceId, q.search(),
        q.searchable(), q.page()));
  }

  public Map<String, Object> browseLlmRuns(int page, int size, String search, UUID id, UUID securityId,
        String status) {
    var q = lookup("llm_runs", page, size, search);
    return rows(repository.browseLlmRuns(q.visible(), id, securityId, statuses(status), q.search(),
        q.searchable(), q.page()));
  }

  public Map<String, Object> browseLlmRunAttempts(int page, int size, String search, String id) {
    var q = lookup("llm_run_attempts", page, size, search);
    return rows(repository.browseLlmRunAttempts(q.visible(), exact(id), q.search(), q.searchable(),
        q.page()));
  }

  public Map<String, Object> browseLlmValidationRounds(int page, int size, String search, String id) {
    var q = lookup("llm_validation_rounds", page, size, search);
    return rows(repository.browseLlmValidationRounds(q.visible(), exact(id), q.search(), q.searchable(),
        q.page()));
  }

  public Map<String, Object> browseLlmResults(int page, int size, String search, UUID id, UUID llmRunId,
        Boolean isCurrent, UUID securityId) {
    var q = lookup("llm_results", page, size, search);
    return rows(repository.browseLlmResults(q.visible(), id, llmRunId, isCurrent, securityId, q.search(),
        q.searchable(), q.page()));
  }

  public Map<String, Object> browseLlmPromptTemplates(int page, int size, String search, UUID id) {
    var q = lookup("llm_prompt_templates", page, size, search);
    return rows(repository.browseLlmPromptTemplates(q.visible(), id, q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseSecurityForeignObservations(int page, int size, String search, UUID id,
        UUID rawPayloadId, UUID dataVersionId, Boolean isCanonical, UUID securityId, Long dataSourceId) {
    var q = lookup("security_foreign_observations", page, size, search);
    return rows(repository.browseSecurityForeignObservations(q.visible(), id, rawPayloadId, dataVersionId,
        isCanonical, securityId, dataSourceId, q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseSecurityReferenceObservations(int page, int size, String search,
        UUID id, UUID rawPayloadId, UUID dataVersionId, UUID securityId, Long dataSourceId) {
    var q = lookup("security_reference_observations", page, size, search);
    return rows(repository.browseSecurityReferenceObservations(q.visible(), id, rawPayloadId,
        dataVersionId, securityId, dataSourceId, q.search(), q.searchable(), q.page()));
  }

  public Map<String, Object> browseAdminCommands(int page, int size, String search, UUID id, String action,
        UUID parentCommandId, String status) {
    var q = lookup("admin_commands", page, size, search);
    return rows(repository.browseAdminCommands(q.visible(), id, exact(action), parentCommandId,
        statuses(status), q.search(), q.searchable(), q.page()));
  }

  private record StorageQueryOutcome(long versionWrittenCount, List<String> writtenPreviewJson, long existingCount,
      List<String> existingPreviewJson, Map<String, String> existingExactFilters) {}

  private StorageQueryOutcome queryStorageOutcome(String table, UUID version, List<UUID> rawIds, String symbol,
      Long dataSourceId, String entityType, String startDate, String endDate) {
    var cols = table == null ? List.<String>of() : columns(table);
    if (cols.isEmpty()) return new StorageQueryOutcome(0, List.of(), 0, List.of(), Map.of());
    List<String> picks = switch (table) {
      case "market_prices" -> List.of("id", "price_timestamp", "interval_code", "open_price", "high_price", "low_price", "close_price", "volume", "is_canonical", "data_version_id", "updated_at");
      case "index_prices" -> List.of("id", "price_timestamp", "interval_code", "close_value", "volume", "is_canonical", "data_version_id");
      case "financial_statements" -> List.of("id", "statement_type", "report_scope", "is_canonical", "is_current", "data_version_id", "created_at");
      case "financial_metrics" -> List.of("id", "as_of_date", "value", "is_canonical", "quality_status", "data_version_id");
      default -> cols.stream().filter(c -> !List.of("raw_text", "payload", "body").contains(c)).limit(8).toList();
    };
    var fields = picks.stream().filter(cols::contains).filter(c -> !AdminJson.sensitive(c)).toList();
    var preview = PageRequest.of(0, 15);
    Page<String> written = Page.empty();
    if ("news_articles".equals(table) ? !rawIds.isEmpty() : version != null && cols.contains("data_version_id")) {
      written = switch (table) {
      case "market_prices" -> repository.writtenMarketPrices(fields, version, preview);
      case "financial_statements" -> repository.writtenFinancialStatements(fields, version, preview);
      case "financial_metrics" -> repository.writtenFinancialMetrics(fields, version, preview);
      case "index_prices" -> repository.writtenIndexPrices(fields, version, preview);
      case "macro_observations" -> repository.writtenMacroObservations(fields, version, preview);
      case "news_articles" -> repository.writtenNewsArticles(fields, rawIds, preview);
      case "security_foreign_observations" -> repository.writtenSecurityForeignObservations(fields, version, preview);
      case "security_reference_observations" -> repository.writtenSecurityReferenceObservations(fields, version, preview);
        default -> Page.empty();
      };
    }
    var filters = new LinkedHashMap<String, String>();
    Page<String> existing = Page.empty();
    if (cols.contains("security_id") && symbol != null && !symbol.isBlank()) {
      var ids = repository.securityIds(symbol.trim());
      if (ids.size() == 1) {
        var security = ids.getFirst();
        filters.put("security_id", security.toString());
        String interval = "QUOTE".equalsIgnoreCase(entityType) ? "snapshot" : "1d";
        if ("market_prices".equals(table)) filters.put("interval_code", interval);
        Long source = cols.contains("data_source_id") ? dataSourceId : null;
        boolean dates = isIsoDate(startDate) && isIsoDate(endDate);
        String start = dates ? startDate : null;
        String end = dates ? endDate : null;
        existing = existingRows(table, fields, security, source, interval, start, end, preview);
        if (source != null) {
          if (existing.isEmpty()) existing = existingRows(table, fields, security, null, interval, start, end, preview);
          else filters.put("data_source_id", source.toString());
        }
      }
    }
    return new StorageQueryOutcome(written.getTotalElements(), written.getContent(),
        existing.getTotalElements(), existing.getContent(), Map.copyOf(filters));
  }

  private Page<String> existingRows(String table, List<String> fields, UUID security, Long source,
      String interval, String start, String end, Pageable preview) {
    return switch (table) {
      case "market_prices" -> repository.existingMarketPrices(fields, security, source, interval, start, end, preview);
      case "financial_statements" -> repository.existingFinancialStatements(fields, security, source, preview);
      case "financial_metrics" -> repository.existingFinancialMetrics(fields, security, source, preview);
      case "security_index_memberships" -> repository.existingSecurityIndexMemberships(fields, security, preview);
      case "security_foreign_observations" -> repository.existingSecurityForeignObservations(fields, security, source, preview);
      case "security_reference_observations" -> repository.existingSecurityReferenceObservations(fields, security, source, preview);
      default -> Page.empty();
    };
  }

  private boolean isIsoDate(String value) {
    return value != null && value.matches("\\d{4}-\\d{2}-\\d{2}");
  }

  public RunInspection inspectRun(UUID runId) {
    JsonNode clicked = repository.findRunDetailJson(runId).map(this::decodeRun)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ingestion run not found"));
    String sourceVersionText = clicked.path("metadata").path("sourceVersionId").asText(null);
    UUID targetVersionId = parseUuid(sourceVersionText);

    JsonNode targetVersion = targetVersionId == null ? null
        : repository.findVersionJsonById(targetVersionId).map(this::decode).orElse(null);
    UUID sourceRunId = targetVersion != null
        ? parseUuid(targetVersion.path("ingestionRunId").asText(null))
        : runId;
    JsonNode sourceRun = sourceRunId == null || sourceRunId.equals(runId)
        ? clicked
        : repository.findRunDetailJson(sourceRunId).map(this::decodeRun).orElse(clicked);
    if (sourceRunId == null) sourceRunId = runId;

    var raws = repository.findRawPayloadMetaJsons(sourceRunId).stream().map(this::decode).toList();
    var validations = repository.findValidationResultJsons(sourceRunId).stream().map(this::decode).toList();
    var versions = new ArrayList<>(repository.findVersionJsonsByRun(sourceRunId).stream().map(this::decode).toList());
    if (versions.isEmpty() && targetVersion != null) versions.add(targetVersion);

    var buildById = new LinkedHashMap<String, JsonNode>();
    for (JsonNode ver : versions) {
      UUID vid = parseUuid(ver.path("id").asText(null));
      if (vid != null) {
        for (String rawJson : repository.findBuildRunDetailJsons(vid)) {
          JsonNode b = decodeRun(rawJson);
          buildById.putIfAbsent(b.path("id").asText(), b);
        }
      }
    }
    if (targetVersionId != null) {
      buildById.putIfAbsent(clicked.path("id").asText(), clicked);
    }
    var buildRuns = List.copyOf(buildById.values());

    JsonNode primaryVersion = targetVersion != null ? targetVersion : (versions.isEmpty() ? null : versions.getFirst());
    UUID primaryVersionId = primaryVersion == null ? null : parseUuid(primaryVersion.path("id").asText(null));
    JsonNode primaryBuild = targetVersionId != null ? clicked : (buildRuns.isEmpty() ? null : buildRuns.getFirst());

    String domain = primaryVersion == null ? null : primaryVersion.path("dataDomain").asText(null);
    String entityType = raws.isEmpty() ? sourceRun.path("requestQueryParams").path("operation").asText(null)
        : raws.getFirst().path("entityType").asText(null);
    String outputTable = resolveOutputTable(domain, entityType);
    String symbol = !raws.isEmpty() && !raws.getFirst().path("sourceSymbol").asText("").isBlank()
        ? raws.getFirst().path("sourceSymbol").asText()
        : sourceRun.path("requestQueryParams").path("symbol").asText(null);
    Long dsId = sourceRun.path("dataSourceId").asLong(-1) >= 0 ? sourceRun.path("dataSourceId").asLong() : null;
    if (!raws.isEmpty() && raws.getFirst().path("dataSourceId").asLong(-1) >= 0) {
      dsId = raws.getFirst().path("dataSourceId").asLong();
    }
    String startDate = sourceRun.path("requestQueryParams").path("startDate").asText(null);
    String endDate = sourceRun.path("requestQueryParams").path("endDate").asText(null);

    List<UUID> rawIds = raws.stream()
        .map(r -> parseUuid(r.path("id").asText(null)))
        .filter(Objects::nonNull).toList();
    var storage = queryStorageOutcome(outputTable, primaryVersionId, rawIds, symbol, dsId, entityType, startDate, endDate);

    long fetched = primaryBuild != null ? primaryBuild.path("fetchedCount").asLong(0) : 0;
    long inserted = primaryBuild != null ? primaryBuild.path("insertedCount").asLong(0) : 0;
    long updated = primaryBuild != null ? primaryBuild.path("updatedCount").asLong(0) : 0;
    JsonNode skipCount = primaryBuild == null ? null : primaryBuild.get("skippedCount");
    Long skipped = skipCount == null || skipCount.isNull() ? null : skipCount.asLong();
    String skipReason = buildSkipReason(skipped == null ? 0 : skipped, outputTable, primaryBuild);

    var outcome = new StorageOutcome(
        outputTable,
        primaryVersionId,
        primaryVersion == null ? null : primaryVersion.path("versionCode").asText(null),
        primaryVersion == null ? null : primaryVersion.path("status").asText(null),
        storage.versionWrittenCount(),
        fetched,
        inserted,
        updated,
        skipped,
        skipReason,
        symbol,
        storage.writtenPreviewJson().stream().map(this::decode).toList(),
        storage.existingCount(),
        storage.existingPreviewJson().stream().map(this::decode).toList(),
        storage.existingExactFilters());

    return new RunInspection(clicked, sourceRun, buildRuns, raws, validations, List.copyOf(versions), outcome);
  }

  private String resolveOutputTable(String domain, String operation) {
    if ("MARKET_INDEX".equals(domain) && "INDEX_MEMBERS".equalsIgnoreCase(operation)) {
      return "security_index_memberships";
    }
    return domain == null ? null : DOMAIN_OUTPUT_TABLES.get(domain);
  }

  private String buildSkipReason(long skipped, String outputTable, JsonNode buildRun) {
    if (skipped <= 0) return null;
    JsonNode breakdown = buildRun == null ? null : buildRun.path("metadata").path("skipBreakdown");
    String tableLabel = outputTable == null ? "target table" : outputTable;
    if (breakdown != null && breakdown.isObject()) {
      long identical = breakdown.path("identicalOrUnchanged").asLong(0);
      long lowerPriority = breakdown.path("lowerPrioritySource").asLong(0);
      long stale = breakdown.path("staleObservation").asLong(0);
      var parts = new ArrayList<String>();
      if (identical > 0) parts.add(identical + " unchanged");
      if (lowerPriority > 0) parts.add(lowerPriority + " from a lower-priority source");
      if (stale > 0) parts.add(stale + " older than the stored observation");
      if (!parts.isEmpty()) {
        return "Skipped " + skipped + " records in " + tableLabel + ": " + String.join(", ", parts) + ".";
      }
    }
    return null;
  }

  private UUID parseUuid(String raw) {
    if (raw == null || raw.isBlank()) return null;
    try { return UUID.fromString(raw.trim()); } catch (IllegalArgumentException e) { return null; }
  }

  private JsonNode decodeRun(String value) {
    var run = (ObjectNode) decode(value);
    for (String field : List.of("dataSourceId", "fetchedCount", "insertedCount", "updatedCount",
        "skippedCount", "rejectedCount", "errorCount", "responseHttpStatus")) {
      JsonNode node = run.get(field);
      if (node != null && node.isTextual()) run.put(field, node.asLong());
    }
    return run;
  }

  public JsonNode decode(String value) {
    try { return AdminJson.safe(json.readTree(value)); }
    catch (Exception e) { throw new IllegalStateException("Invalid stored JSON"); }
  }
  public HistoryPage<RunSummary> runHistory(
          int page, int size, UUID ingestionJobId, String status, String search) {
      var pageable = HistoryPage.request(page, size, search);
      var records = repository.findRunHistory(
              ingestionJobId, status.trim(), search.trim(), pageable);
      return HistoryPage.from(records.map(RunSummary::from));
  }
}
