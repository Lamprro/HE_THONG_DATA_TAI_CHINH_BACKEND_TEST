package com.hethongdata.taichinh.service.admin;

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
    return repository.summary();
  }
  /** Titles for article ids, preserving the caller's order. */
  public List<NewsCandidate> articleTitles(List<UUID> ids) {
    return repository.articleTitles(ids);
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
  public Map<String,Object> browse(String table, int page, int size, String search, String runId, String status) {
    return browse(table,page,size,search,runId,status,Map.of());
  }
  public Map<String,Object> browse(String table, int page, int size, String search, String runId, String status,Map<String,String> exact) {
    return browse(table,page,size,search,runId,status,exact,false);
  }

  public Map<String,Object> browse(String table, int page, int size, String search, String runId, String status,
      Map<String,String> exact, boolean rowOnly) {
    if (!TABLES.contains(table)) throw new IllegalArgumentException("Dataset is not available in the admin browser");
    if (page < 0 || size < 1 || size > 500 || page > 100000) throw new IllegalArgumentException("Invalid page or size (1..500)");
    if (rowOnly && (!"admin_commands".equals(table) || page != 0 || size != 1 || parseUuid(exact.get("id")) == null)) {
      throw new IllegalArgumentException("Single command row requires a command ID, page 0 and size 1");
    }
    var cols = columns(table);
    if (cols.isEmpty()) throw new IllegalArgumentException("Dataset is not installed on this deployment");
    var omitted=omitted(table);
    List<String> visible = cols.stream().filter(c -> !omitted.contains(c) && !sensitive(c)).toList();
    var searchable = repository.searchableColumns(table, visible);

    for(var entry:exact.entrySet()) {
      if(entry.getValue()==null || entry.getValue().isBlank()) continue;
      if(!EXACT.contains(entry.getKey()) || !cols.contains(entry.getKey()))
        throw new IllegalArgumentException("Unsupported dataset filter: "+entry.getKey());
      if(entry.getValue().length()>200) throw new IllegalArgumentException("Exact filter is limited to 200 characters");
    }
    if (search != null && !search.isBlank() && search.length()>100) {
      throw new IllegalArgumentException("Search is limited to 100 characters");
    }
    if (runId != null && !runId.isBlank() && !cols.contains("ingestion_run_id")) {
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
    var result = repository.browse(table, cols, projection, searchable, page, size, search, runId, status, exact);
    var rows = result.rawRows().stream().map(this::decode).toList();
    if (rowOnly) return Map.of("rows", rows);
    return Map.of("rows", rows, "total", result.total(), "page", page, "size", size,
        "columns", visible, "numberEncoding", "decimal strings preserve precision", "omittedColumns", omitted);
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
    var storage = repository.queryStorageOutcome(outputTable, primaryVersionId, rawIds, symbol, dsId, entityType, startDate, endDate);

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
    String tableLabel = outputTable == null ? "bảng đích" : outputTable;
    if (breakdown != null && breakdown.isObject()) {
      long identical = breakdown.path("identicalOrUnchanged").asLong(0);
      long lowerPriority = breakdown.path("lowerPrioritySource").asLong(0);
      long stale = breakdown.path("staleObservation").asLong(0);
      var parts = new ArrayList<String>();
      if (identical > 0) parts.add(identical + " bản ghi trùng hoàn toàn (không có thay đổi)");
      if (lowerPriority > 0) parts.add(lowerPriority + " bản ghi trùng từ nguồn ưu tiên thấp hơn");
      if (stale > 0) parts.add(stale + " bản ghi cũ hơn thời điểm đã lưu");
      if (!parts.isEmpty()) {
        return "Bỏ qua " + skipped + " bản ghi trong " + tableLabel + ": " + String.join(", ", parts) + ".";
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
}
