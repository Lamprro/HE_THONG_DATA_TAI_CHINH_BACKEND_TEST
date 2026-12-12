package com.hethongdata.taichinh.service.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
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
  private static final Set<String> EXACT = Set.of("id","raw_payload_id","data_version_id","validation_target","llm_run_id",
      "is_canonical","is_current","is_active","action","ingestion_job_id","security_id","data_source_id","parent_command_id",
      "run_id","request_id","symbol","source_raw_payload_id","report_scope","revision_status",
      "data_domain","rule_code","severity","handling_status","result_status","interval_code","ingestion_run_id");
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
  private Set<String> omitted(String table) {
    var result=new HashSet<>(OMIT);
    return result;
  }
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
    var jobs = repository.jobCounts().stream().map(row -> new JobCount((Boolean) row[0], count(row[1]))).toList();
    var versions = repository.versionCounts().stream()
        .map(row -> new VersionCount((String) row[0], (String) row[1], count(row[2]))).toList();
    var validation = repository.validationCounts().stream()
        .map(row -> new ValidationCount((String) row[0], (String) row[1], count(row[2]))).toList();
    return new Summary(jobs, statusCounts(repository.commandCounts()), statusCounts(repository.runCounts()), versions, validation);
  }

  private long count(Object value) {
    return ((Number) value).longValue();
  }

  private List<StatusCount> statusCounts(List<Object[]> rows) {
    return rows.stream().map(row -> new StatusCount((String) row[0], count(row[1]))).toList();
  }

  public List<NewsCandidate> articleTitles(List<UUID> ids) {
    if (ids.isEmpty()) return List.of();
    return repository.articleTitles(ids).stream().map(row -> new NewsCandidate((UUID) row[0], (String) row[1],
        row[2] == null ? null : java.time.Instant.EPOCH.plus(count(row[2]), java.time.temporal.ChronoUnit.MICROS)))
        .sorted(Comparator.comparingInt(row -> ids.indexOf(row.articleId()))).toList();
  }

  public List<IssueReview> issueReviews(UUID id) {
    var result = validation.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    if (result.getResolutionNote() == null) return List.of();
    String principal = result.getResolvedByUserId() == null ? null : accounts.findByUserId(result.getResolvedByUserId())
        .map(account -> account.getUsername()).orElse(null);
    return List.of(new IssueReview(id, "ISSUE_REVIEWED", result.getResolutionNote(), principal, result.getResolvedAt()));
  }

  @Transactional
  public ReviewReceipt reviewIssue(UUID id, String note, String username) {
    if (note == null || note.isBlank() || note.length() > 2000) {
      throw new IllegalArgumentException("A reason (1..2000) is required");
    }
    var account = accounts.findTop2ByUsername(username);
    if (account.size() != 1 || account.getFirst().getUserId() == null) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin account has no unique user profile");
    }
    var result = validation.findForReview(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    result.recordReview(account.getFirst().getUserId(), note);
    return new ReviewReceipt(id, id, false);
  }

  public boolean databaseUp() {
    return repository.databaseUp();
  }
  public List<Map<String, Object>> tables() {
    return TABLES.stream().map(name -> {
      var columns = columns(name);
      return Map.<String,Object>of("name", name, "available", !columns.isEmpty(), "columns", columns,
          "exactFilters",columns.stream().filter(EXACT::contains).toList(),"omittedColumns",omitted(name));
    }).toList();
  }
  private List<String> columns(String name) {
    return repository.columns(name);
  }
  public Map<String,Object> browse(String table, int page, int size, String search, UUID runId, String status,
      DatasetFilters filters, boolean rowOnly) {
    if (!TABLES.contains(table)) throw new IllegalArgumentException("Dataset is not available in the admin browser");
    if (page < 0 || size < 1 || size > 500 || page > 100000) throw new IllegalArgumentException("Invalid page or size (1..500)");
    if (rowOnly && (!"admin_commands".equals(table) || page != 0 || size != 1 || parseUuid(filters.id()) == null)) {
      throw new IllegalArgumentException("Single command row requires a command ID, page 0 and size 1");
    }
    var cols = columns(table);
    if (cols.isEmpty()) throw new IllegalArgumentException("Dataset is not installed on this deployment");
    var omitted=omitted(table);
    List<String> visible = cols.stream().filter(c -> !omitted.contains(c) && !sensitive(c)).toList();
    var searchable = repository.searchableColumns(table, visible);

    if (search != null && !search.isBlank() && search.length()>100) {
      throw new IllegalArgumentException("Search is limited to 100 characters");
    }
    if (runId != null && !cols.contains("ingestion_run_id")) {
      throw new IllegalArgumentException("Dataset has no ingestion run filter");
    }
    if (status != null && !status.isBlank()) {
      String column = cols.contains("result_status") ? "result_status" : "status";
      if (!cols.contains(column)) throw new IllegalArgumentException("Dataset has no status filter");
    }

    List<String> projection = rowOnly
        ? List.of("id", "action", "status", "created_at", "reason", "principal", "started_at").stream()
            .filter(visible::contains).toList()
        : visible;
    var result = datasetPage(table, cols, projection, searchable,
        rowOnly ? Pageable.unpaged() : PageRequest.of(page, size), search, runId, status, filters);
    var rows = result.getContent().stream().map(this::decode).toList();
    if (rowOnly) return Map.of("rows", rows);
    return Map.of("rows", rows, "total", result.getTotalElements(), "page", page, "size", size,
        "columns", visible, "numberEncoding", "decimal strings preserve precision", "omittedColumns", omitted);
  }

  private void validateFilter(List<String> columns, String column, Object value) {
    if (value == null || value instanceof String text && text.isBlank()) return;
    if (!columns.contains(column)) throw new IllegalArgumentException("Unsupported dataset filter: " + column);
    if (value instanceof String text && text.length() > 200)
      throw new IllegalArgumentException("Exact filter is limited to 200 characters");
  }

  private String optional(String value) {
    return value == null || value.isBlank() ? null : value;
  }

  private Page<String> datasetPage(String table, List<String> cols, List<String> visible, List<String> searchable,
      Pageable page, String search, UUID runId, String status, DatasetFilters criteria) {
    validateFilter(cols, "id", criteria.id());
    String id = optional(criteria.id());
    UUID uuid = parseUuid(id);
    Long numericId = null;
    if (id != null) {
      switch (table) {
        case "index_prices", "macro_observations", "market_prices", "metric_definitions", "validation_rules" -> {
          try { numericId = Long.valueOf(id); }
          catch (NumberFormatException ex) { return Page.empty(page); }
        }
        case "llm_run_attempts", "llm_validation_rounds" -> { /* Legacy identifiers are text. */ }
        default -> { if (uuid == null) return Page.empty(page); }
      }
    }
    validateFilter(cols, "raw_payload_id", criteria.rawPayloadId());
    validateFilter(cols, "data_version_id", criteria.dataVersionId());
    validateFilter(cols, "validation_target", criteria.validationTarget());
    validateFilter(cols, "llm_run_id", criteria.llmRunId());
    validateFilter(cols, "is_canonical", criteria.isCanonical());
    validateFilter(cols, "is_current", criteria.isCurrent());
    validateFilter(cols, "is_active", criteria.isActive());
    validateFilter(cols, "action", criteria.action());
    validateFilter(cols, "ingestion_job_id", criteria.ingestionJobId());
    validateFilter(cols, "security_id", criteria.securityId());
    validateFilter(cols, "data_source_id", criteria.dataSourceId());
    validateFilter(cols, "parent_command_id", criteria.parentCommandId());
    validateFilter(cols, "run_id", criteria.runId());
    validateFilter(cols, "request_id", criteria.requestId());
    validateFilter(cols, "symbol", criteria.symbol());
    validateFilter(cols, "source_raw_payload_id", criteria.sourceRawPayloadId());
    validateFilter(cols, "report_scope", criteria.reportScope());
    validateFilter(cols, "revision_status", criteria.revisionStatus());
    validateFilter(cols, "data_domain", criteria.dataDomain());
    validateFilter(cols, "rule_code", criteria.ruleCode());
    validateFilter(cols, "severity", criteria.severity());
    validateFilter(cols, "handling_status", criteria.handlingStatus());
    validateFilter(cols, "result_status", criteria.resultStatus());
    validateFilter(cols, "interval_code", criteria.intervalCode());
    validateFilter(cols, "ingestion_run_id", criteria.ingestionRunId());

    if (runId != null && criteria.ingestionRunId() != null && !runId.equals(criteria.ingestionRunId())) return Page.empty(page);
    validateFilter(cols, "ingestion_run_id", runId);
    UUID ingestionRunId = runId == null ? criteria.ingestionRunId() : runId;
    search = search == null || search.isBlank() ? "" : search;
    if (searchable.isEmpty()) searchable = List.of("");
    String statuses = status == null ? "" : Arrays.stream(status.split(",")).map(String::trim)
        .filter(part -> !part.isEmpty()).collect(java.util.stream.Collectors.joining(","));
    if (statuses.isEmpty() && status != null && !status.isBlank()) return Page.empty(page);
    return switch (table) {
      case "ingestion_runs" -> repository.browseIngestionRuns(visible,
          uuid, criteria.ingestionJobId(), criteria.dataSourceId(), statuses, search, searchable, page);
      case "raw_payloads" -> repository.browseRawPayloads(visible,
          uuid, criteria.securityId(), criteria.dataSourceId(), ingestionRunId, search, searchable, page);
      case "validation_results" -> repository.browseValidationResults(visible,
          uuid, criteria.rawPayloadId(), optional(criteria.validationTarget()), criteria.llmRunId(), optional(criteria.ruleCode()), optional(criteria.severity()), optional(criteria.handlingStatus()), optional(criteria.resultStatus()), ingestionRunId, statuses, search, searchable, page);
      case "validation_rules" -> repository.browseValidationRules(visible,
          numericId, criteria.isActive(), optional(criteria.dataDomain()), optional(criteria.severity()), search, searchable, page);
      case "data_versions" -> repository.browseDataVersions(visible,
          uuid, optional(criteria.dataDomain()), ingestionRunId, statuses, search, searchable, page);
      case "market_prices" -> repository.browseMarketPrices(visible,
          numericId, criteria.rawPayloadId(), criteria.dataVersionId(), criteria.isCanonical(), criteria.securityId(), criteria.dataSourceId(), optional(criteria.intervalCode()), search, searchable, page);
      case "financial_statements" -> repository.browseFinancialStatements(visible,
          uuid, criteria.rawPayloadId(), criteria.dataVersionId(), criteria.isCanonical(), criteria.isCurrent(), criteria.securityId(), criteria.dataSourceId(), optional(criteria.reportScope()), search, searchable, page);
      case "financial_statement_items" -> repository.browseFinancialStatementItems(visible,
          uuid, search, searchable, page);
      case "financial_periods" -> repository.browseFinancialPeriods(visible,
          uuid, search, searchable, page);
      case "financial_metrics" -> repository.browseFinancialMetrics(visible,
          uuid, criteria.rawPayloadId(), criteria.dataVersionId(), criteria.isCanonical(), criteria.securityId(), criteria.dataSourceId(), search, searchable, page);
      case "metric_definitions" -> repository.browseMetricDefinitions(visible,
          numericId, search, searchable, page);
      case "market_indices" -> repository.browseMarketIndices(visible,
          uuid, criteria.isActive(), search, searchable, page);
      case "index_prices" -> repository.browseIndexPrices(visible,
          numericId, criteria.rawPayloadId(), criteria.dataVersionId(), criteria.isCanonical(), criteria.dataSourceId(), optional(criteria.intervalCode()), search, searchable, page);
      case "security_index_memberships" -> repository.browseSecurityIndexMemberships(visible,
          uuid, criteria.securityId(), search, searchable, page);
      case "macro_series" -> repository.browseMacroSeries(visible,
          uuid, criteria.isActive(), criteria.dataSourceId(), search, searchable, page);
      case "macro_observations" -> repository.browseMacroObservations(visible,
          numericId, criteria.rawPayloadId(), criteria.dataVersionId(), search, searchable, page);
      case "news_articles" -> repository.browseNewsArticles(visible,
          uuid, criteria.rawPayloadId(), criteria.dataSourceId(), search, searchable, page);
      case "llm_runs" -> repository.browseLlmRuns(visible,
          uuid, criteria.securityId(), statuses, search, searchable, page);
      case "llm_run_attempts" -> repository.browseLlmRunAttempts(visible,
          id, search, searchable, page);
      case "llm_validation_rounds" -> repository.browseLlmValidationRounds(visible,
          id, search, searchable, page);
      case "llm_results" -> repository.browseLlmResults(visible,
          uuid, criteria.llmRunId(), criteria.isCurrent(), criteria.securityId(), search, searchable, page);
      case "llm_prompt_templates" -> repository.browseLlmPromptTemplates(visible,
          uuid, search, searchable, page);
      case "security_foreign_observations" -> repository.browseSecurityForeignObservations(visible,
          uuid, criteria.rawPayloadId(), criteria.dataVersionId(), criteria.isCanonical(), criteria.securityId(), criteria.dataSourceId(), search, searchable, page);
      case "security_reference_observations" -> repository.browseSecurityReferenceObservations(visible,
          uuid, criteria.rawPayloadId(), criteria.dataVersionId(), criteria.securityId(), criteria.dataSourceId(), search, searchable, page);
      case "admin_commands" -> repository.browseAdminCommands(visible,
          uuid, optional(criteria.action()), criteria.parentCommandId(), statuses, search, searchable, page);
      default -> throw new IllegalArgumentException("Unsupported dataset");
    };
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
    var fields = picks.stream().filter(cols::contains).filter(c -> !sensitive(c)).toList();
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
    try { return safe(json.readTree(value)); }
    catch (Exception e) { throw new IllegalStateException("Invalid stored JSON"); }
  }
  public static boolean sensitive(String key) {
    return key.toLowerCase(Locale.ROOT).matches(".*(token|secret|password|authorization|cookie|credential|api.?key|private.?key).*" );
  }
  static JsonNode safe(ObjectMapper json, String text) {
    if (text == null) return null;
    try { return safe(json.readTree(text)); }
    catch (JsonProcessingException e) { return TextNode.valueOf("Invalid stored JSON"); }
  }

  public static JsonNode safe(JsonNode value) {
    if (value.isObject()) {
      ObjectNode out = JsonNodeFactory.instance.objectNode();
      value.fields().forEachRemaining(e -> out.set(e.getKey(), sensitive(e.getKey())
          ? TextNode.valueOf("[redacted]") : safe(e.getValue()))); return out;
    }
    if (value.isArray()) { var out=JsonNodeFactory.instance.arrayNode(); value.forEach(v -> out.add(safe(v))); return out; }
    if (value.isNumber()) return TextNode.valueOf(value.asText());
    if (value.isTextual()) return TextNode.valueOf(value.asText()
        .replaceAll("(?i)Bearer\\s+[^\\s\"']+", "Bearer [redacted]")
        .replaceAll("(?i)((?:token|api_key|apiKey|password|secret)=)[^&\\s]+", "$1[redacted]"));
    return value;
  }

  public static String cleanText(String value) {
    return value == null ? null : safe(TextNode.valueOf(value)).asText();
  }

  public HistoryPage<RunSummary> runHistory(
          int page, int size, UUID ingestionJobId, String status, String search) {
      var pageable = HistoryPage.request(page, size, search);
      var records = repository.findRunHistory(
              ingestionJobId, status.trim(), search.trim(), pageable);
      return HistoryPage.from(records.map(row -> new RunSummary(
              row.getId(), row.getIngestionJobId(), row.getDataSourceId(),
              row.getSourceCode(), row.getStatus(), row.getStartedAt(),
              row.getFetchedCount(), row.getInsertedCount(), row.getUpdatedCount(),
              row.getSkippedCount(), row.getErrorCount(), row.getSymbol())));
  }
}
