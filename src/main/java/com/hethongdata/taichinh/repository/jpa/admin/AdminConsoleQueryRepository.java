package com.hethongdata.taichinh.repository.jpa.admin;

import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

import java.util.*;
import org.springframework.stereotype.Repository;

@Repository
public class AdminConsoleQueryRepository {
  public record BrowseResult(List<String> rawRows, long total) {}
  public record StorageQueryOutcome(
      long versionWrittenCount,
      List<String> writtenPreviewJson,
      long existingCount,
      List<String> existingPreviewJson,
      Map<String, String> existingExactFilters) {}

  private static final Set<String> ALLOWED_OUTPUT_TABLES = Set.of(
      "market_prices", "index_prices", "financial_statements", "financial_metrics",
      "security_index_memberships", "macro_observations",
      "security_foreign_observations", "security_reference_observations", "news_articles");

  private final EntityManager entities;

  public AdminConsoleQueryRepository(EntityManager entities) {
    this.entities = entities;
  }

  public Summary summary() {
    var jobs = rows("select is_active,count(*) from ingestion_jobs group by is_active", Object[].class, Map.of())
        .stream().map(row -> new JobCount((Boolean) row[0], count(row[1]))).toList();
    var versions = rows("select data_domain,status,count(*) from data_versions group by data_domain,status",
        Object[].class, Map.of()).stream()
        .map(row -> new VersionCount((String) row[0], (String) row[1], count(row[2]))).toList();
    var validation = rows("""
        select validation_target,result_status,count(*) from validation_results group by validation_target,result_status
        """, Object[].class, Map.of()).stream()
        .map(row -> new ValidationCount((String) row[0], (String) row[1], count(row[2]))).toList();
    return new Summary(jobs,
        statusCounts("select status,count(*) from admin_commands group by status"),
        statusCounts("select status,count(*) from ingestion_runs group by status"),
        versions, validation);
  }

  private List<StatusCount> statusCounts(String sql) {
    return rows(sql, Object[].class, Map.of()).stream()
        .map(row -> new StatusCount((String) row[0], count(row[1]))).toList();
  }

  public List<NewsCandidate> articleTitles(List<UUID> ids) {
    if (ids.isEmpty()) return List.of();
    return rows("select id,title,cast(extract(epoch from published_at)*1000000 as bigint) from news_articles where id in (:ids)", Object[].class, Map.of("ids", ids))
        .stream().map(row -> new NewsCandidate((UUID) row[0], (String) row[1],
            row[2] == null ? null : java.time.Instant.EPOCH.plus(count(row[2]), java.time.temporal.ChronoUnit.MICROS)))
        .sorted(Comparator.comparingInt(row -> ids.indexOf(row.articleId()))).toList();
  }

  public boolean databaseUp() {
    return count(query("select 1", Integer.class, Map.of()).getSingleResult()) == 1;
  }

  public List<String> columns(String table) {
    return rows("select column_name from information_schema.columns where table_schema=current_schema() "
        + "and table_name=:name order by ordinal_position", String.class, Map.of("name", table));
  }

  public List<String> searchableColumns(String table, List<String> visible) {
    return rows("select column_name from information_schema.columns where table_schema=current_schema() "
        + "and table_name=:table and data_type not in ('json','jsonb','bytea','ARRAY','USER-DEFINED') order by ordinal_position",
        String.class, Map.of("table", table)).stream().filter(visible::contains).toList();
  }

  private record ExactFilters(List<String> columns, List<String> conditions, Map<String, Object> bindings) {
    void add(String column, Object value) {
      if (value == null || value instanceof String text && text.isBlank()) return;
      if (!columns.contains(column)) throw new IllegalArgumentException("Unsupported dataset filter: " + column);
      if (value instanceof String text && text.length() > 200)
        throw new IllegalArgumentException("Exact filter is limited to 200 characters");
      String key = "exact_" + column;
      String field = value instanceof String ? "cast(t." + column + " as text)" : "t." + column;
      conditions.add(field + "=:" + key);
      bindings.put(key, value);
    }
  }

  public BrowseResult browse(String table, List<String> cols, List<String> visible, List<String> searchable,
      int page, int size, String search, UUID runId, String status, DatasetFilters criteria) {
    var labels = new LinkedHashMap<String, String>();
    if (cols.contains("security_id")) labels.put("symbol", "(select s.symbol from securities s where s.id=t.security_id)");
    if (cols.contains("company_id")) labels.put("company_name", "(select c.legal_name from companies c where c.id=t.company_id)");
    if (cols.contains("data_source_id")) labels.put("source_code", "(select s.code from data_sources s where s.id=t.data_source_id)");
    if (cols.contains("metric_definition_id")) labels.put("metric_code", "(select d.code from metric_definitions d where d.id=t.metric_definition_id)");
    if (cols.contains("financial_period_id")) labels.put("period_end", "(select p.end_date from financial_periods p where p.id=t.financial_period_id)");
    if (cols.contains("financial_statement_id")) {
      labels.put("symbol", "(select s.symbol from financial_statements f join securities s on s.id=f.security_id where f.id=t.financial_statement_id)");
      labels.put("period_end", "(select p.end_date from financial_statements f join financial_periods p on p.id=f.financial_period_id where f.id=t.financial_statement_id)");
      labels.put("statement_type", "(select f.statement_type from financial_statements f where f.id=t.financial_statement_id)");
    }
    if ("data_versions".equals(table)) {
      labels.put("symbol", "(select coalesce(max(p.source_symbol), max(r.request_query_params->>'symbol')) from raw_payloads p left join ingestion_runs r on r.id=t.ingestion_run_id where p.ingestion_run_id=t.ingestion_run_id)");
      labels.put("build_run_id", "(select cast(r.id as text) from ingestion_runs r where r.metadata->>'sourceVersionId'=cast(t.id as text) order by r.started_at desc nulls last, r.id desc limit 1)");
      labels.put("build_inserted", "(select r.inserted_count from ingestion_runs r where r.metadata->>'sourceVersionId'=cast(t.id as text) order by r.started_at desc nulls last, r.id desc limit 1)");
      labels.put("build_updated", "(select r.updated_count from ingestion_runs r where r.metadata->>'sourceVersionId'=cast(t.id as text) order by r.started_at desc nulls last, r.id desc limit 1)");
      labels.put("build_skipped", "(select case when (r.metadata->>'skipped') ~ '^[0-9]+$' then cast(r.metadata->>'skipped' as bigint) end from ingestion_runs r where r.metadata->>'sourceVersionId'=cast(t.id as text) order by r.started_at desc nulls last, r.id desc limit 1)");
    }
    if ("validation_results".equals(table)) {
      labels.put("symbol", "(select coalesce(p.source_symbol, r.request_query_params->>'symbol') from raw_payloads p left join ingestion_runs r on r.id=t.ingestion_run_id where p.id=t.raw_payload_id)");
    }
    if ("ingestion_runs".equals(table)) {
      labels.put("skipped_count", "case when (t.metadata->>'skipped') ~ '^[0-9]+$' then cast(t.metadata->>'skipped' as bigint) end");
      labels.put("source_version_id", "t.metadata->>'sourceVersionId'");
    }

    var filters = new ArrayList<String>();
    var params = new HashMap<String, Object>();
    var exact = new ExactFilters(cols, filters, params);
    exact.add("id", criteria.id());
    exact.add("raw_payload_id", criteria.rawPayloadId());
    exact.add("data_version_id", criteria.dataVersionId());
    exact.add("validation_target", criteria.validationTarget());
    exact.add("llm_run_id", criteria.llmRunId());
    exact.add("is_canonical", criteria.isCanonical());
    exact.add("is_current", criteria.isCurrent());
    exact.add("is_active", criteria.isActive());
    exact.add("action", criteria.action());
    exact.add("ingestion_job_id", criteria.ingestionJobId());
    exact.add("security_id", criteria.securityId());
    exact.add("data_source_id", criteria.dataSourceId());
    exact.add("parent_command_id", criteria.parentCommandId());
    exact.add("run_id", criteria.runId());
    exact.add("request_id", criteria.requestId());
    exact.add("symbol", criteria.symbol());
    exact.add("source_raw_payload_id", criteria.sourceRawPayloadId());
    exact.add("report_scope", criteria.reportScope());
    exact.add("revision_status", criteria.revisionStatus());
    exact.add("data_domain", criteria.dataDomain());
    exact.add("rule_code", criteria.ruleCode());
    exact.add("severity", criteria.severity());
    exact.add("handling_status", criteria.handlingStatus());
    exact.add("result_status", criteria.resultStatus());
    exact.add("interval_code", criteria.intervalCode());
    exact.add("ingestion_run_id", criteria.ingestionRunId());

    if (search != null && !search.isBlank()) {
      var searches = new ArrayList<String>();
      searchable.forEach(c -> searches.add("cast(t.\"" + c + "\" as text) ilike :q escape chr(92)"));
      if (cols.contains("security_id")) searches.add("t.security_id in (select s.id from securities s where s.symbol ilike :q escape chr(92))");
      if (cols.contains("financial_statement_id")) searches.add("t.financial_statement_id in (select f.id from financial_statements f join securities s on s.id=f.security_id where s.symbol ilike :q escape chr(92))");
      if (cols.contains("metric_definition_id")) searches.add("t.metric_definition_id in (select d.id from metric_definitions d where d.code ilike :q escape chr(92))");
      if ("data_versions".equals(table)) {
        searches.add("t.ingestion_run_id in (select p.ingestion_run_id from raw_payloads p where p.source_symbol ilike :q escape chr(92))");
      }
      if ("validation_results".equals(table)) {
        searches.add("t.raw_payload_id in (select p.id from raw_payloads p where p.source_symbol ilike :q escape chr(92))");
      }
      if ("ingestion_runs".equals(table)) {
        searches.add("t.request_query_params->>'symbol' ilike :q escape chr(92)");
        searches.add("t.request_query_params->>'operation' ilike :q escape chr(92)");
      }
      filters.add(searches.isEmpty() ? "false" : "(" + String.join(" or ", searches) + ")");
      if (!searches.isEmpty()) params.put("q", "%" + search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
    }

    if (runId != null) {
      filters.add("t.ingestion_run_id=:runId");
      params.put("runId", runId);
    }

    if (status != null && !status.isBlank()) {
      String column = cols.contains("result_status") ? "result_status" : "status";
      if (status.contains(",")) {
        var parts = Arrays.stream(status.split(",")).map(String::trim).filter(s -> !s.isBlank()).toList();
        var keys = new ArrayList<String>();
        for (int i = 0; i < parts.size(); i++) {
          String k = "status" + i;
          keys.add(":" + k);
          params.put(k, parts.get(i));
        }
        filters.add(keys.isEmpty() ? "false" : "cast(t." + column + " as text) in (" + String.join(",", keys) + ")");
      } else {
        filters.add("cast(t." + column + " as text)=:status");
        params.put("status", status);
      }
    }

    String where = filters.isEmpty() ? "" : " where " + String.join(" and ", filters);
    String source = " from " + table + " t" + where;
    long total = count(query("select count(*)" + source, Long.class, params).getSingleResult());

    String projection = "jsonb_build_object(" + visible.stream()
        .map(c -> "'" + c + "',t.\"" + c + "\"").collect(java.util.stream.Collectors.joining(",")) + ")";
    if (!labels.isEmpty()) {
      projection += " || jsonb_build_object(" + labels.entrySet().stream()
          .map(e -> "'" + e.getKey() + "'," + e.getValue()).collect(java.util.stream.Collectors.joining(",")) + ")";
    }

    String time = List.of("checked_at", "created_at", "started_at", "registered_at", "observed_at").stream().filter(cols::contains).findFirst().orElse(null);
    String order = time == null ? "" : "t." + time + " desc nulls last,";
    order += cols.contains("id") ? "t.id desc" : "cast(" + projection + " as text)";

    params.put("limit", size);
    params.put("offset", (long) page * size);

    var rows = rows("select cast(" + projection + " as text)" + source + " order by " + order + " limit :limit offset :offset",
        String.class, params);

    return new BrowseResult(rows, total);
  }

  public Optional<String> findRunDetailJson(UUID runId) {
    var list = rows(runProjectionSql() + " where r.id = :runId limit 1", String.class, Map.of("runId", runId));
    return list.stream().findFirst();
  }

  public List<String> findBuildRunDetailJsons(UUID versionId) {
    return rows(
        runProjectionSql() + " where r.metadata->>'sourceVersionId' = :versionId order by r.started_at desc nulls last, r.id desc limit 20",
        String.class,
        Map.of("versionId", versionId.toString()));
  }

  private String runProjectionSql() {
    return """
        select cast(jsonb_build_object(
          'id', r.id,
          'ingestionJobId', r.ingestion_job_id,
          'jobCode', j.code,
          'jobName', j.name,
          'dataSourceId', r.data_source_id,
          'dataSourceCode', ds.code,
          'dataSourceName', ds.name,
          'triggerType', r.trigger_type,
          'status', r.status,
          'startedAt', r.started_at,
          'finishedAt', r.finished_at,
          'fetchedCount', r.fetched_count,
          'insertedCount', r.inserted_count,
          'updatedCount', r.updated_count,
          'skippedCount', case
            when (r.metadata->>'skipped') ~ '^[0-9]+$' then cast(r.metadata->>'skipped' as bigint)
            end,
          'rejectedCount', r.rejected_count,
          'errorCount', r.error_count,
          'errorMessage', r.error_message,
          'metadata', r.metadata,
          'requestMethod', r.request_method,
          'requestUrl', r.request_url,
          'responseHttpStatus', r.response_http_status,
          'responseContentType', r.response_content_type,
          'requestQueryParams', r.request_query_params,
          'createdAt', r.created_at
        ) as text)
        from ingestion_runs r
        left join ingestion_jobs j on j.id = r.ingestion_job_id
        left join data_sources ds on ds.id = r.data_source_id
        """;
  }

  public List<String> findRawPayloadMetaJsons(UUID sourceRunId) {
    return rows("""
        select cast(jsonb_build_object(
          'id', p.id,
          'ingestionRunId', p.ingestion_run_id,
          'dataSourceId', p.data_source_id,
          'externalKey', p.external_key,
          'entityType', p.entity_type,
          'sourceSymbol', p.source_symbol,
          'sourceUrl', p.source_url,
          'contentType', p.content_type,
          'checksumSha256', p.checksum_sha256,
          'fetchedAt', p.fetched_at,
          'createdAt', p.created_at
        ) as text)
        from raw_payloads p
        where p.ingestion_run_id = :runId
        order by p.fetched_at desc, p.id desc
        """, String.class, Map.of("runId", sourceRunId));
  }

  public List<String> findValidationResultJsons(UUID sourceRunId) {
    return rows("""
        select cast(jsonb_build_object(
          'id', v.id,
          'validationRuleId', v.validation_rule_id,
          'ruleCode', v.rule_code,
          'severity', v.severity,
          'ingestionRunId', v.ingestion_run_id,
          'rawPayloadId', v.raw_payload_id,
          'status', v.result_status,
          'handlingStatus', v.handling_status,
          'observedValue', v.observed_value,
          'expectedValue', v.expected_value,
          'message', v.message,
          'checkedAt', v.checked_at,
          'resolvedByUserId', v.resolved_by_user_id,
          'resolvedAt', v.resolved_at,
          'resolutionNote', v.resolution_note
        ) as text)
        from validation_results v
        where v.ingestion_run_id = :runId
        order by v.checked_at desc, v.id desc
        limit 100
        """, String.class, Map.of("runId", sourceRunId));
  }

  public List<String> findVersionJsonsByRun(UUID sourceRunId) {
    return rows(versionProjectionSql() + " where v.ingestion_run_id = :runId order by v.created_at desc, v.id desc",
        String.class, Map.of("runId", sourceRunId));
  }

  public Optional<String> findVersionJsonById(UUID versionId) {
    return rows(versionProjectionSql() + " where v.id = :id limit 1", String.class, Map.of("id", versionId))
        .stream().findFirst();
  }

  private String versionProjectionSql() {
    return """
        select cast(jsonb_build_object(
          'id', v.id,
          'dataDomain', v.data_domain,
          'versionCode', v.version_code,
          'status', v.status,
          'parentDataVersionId', v.parent_data_version_id,
          'ingestionRunId', v.ingestion_run_id,
          'effectiveFrom', v.effective_from,
          'effectiveTo', v.effective_to,
          'rowCount', v.row_count,
          'checksumSha256', v.checksum_sha256,
          'notes', v.notes,
          'createdAt', v.created_at,
          'activatedAt', v.activated_at
        ) as text)
        from data_versions v
        """;
  }

  public StorageQueryOutcome queryStorageOutcome(
      String outputTable,
      UUID versionId,
      List<UUID> rawPayloadIds,
      String symbol,
      Long dataSourceId,
      String entityType,
      String startDate,
      String endDate) {
    if (outputTable == null || !ALLOWED_OUTPUT_TABLES.contains(outputTable)) {
      return new StorageQueryOutcome(0, List.of(), 0, List.of(), Map.of());
    }
    var cols = columns(outputTable);
    if (cols.isEmpty()) {
      return new StorageQueryOutcome(0, List.of(), 0, List.of(), Map.of());
    }
    String previewExpr = previewProjection(outputTable, cols);
    String orderExpr = previewOrder(cols);

    // 1. Query records tagged with this specific data_version_id (or raw_payload_ids for news_articles)
    long writtenCount = 0;
    List<String> writtenPreview = List.of();
    if ("news_articles".equals(outputTable) && cols.contains("raw_payload_id") && !rawPayloadIds.isEmpty()) {
      writtenCount = count(query("select count(*) from news_articles t where t.raw_payload_id in (:rawIds)",
          Long.class, Map.of("rawIds", rawPayloadIds)).getSingleResult());
      if (writtenCount > 0) {
        writtenPreview = rows(
            "select cast(" + previewExpr + " as text) from news_articles t where t.raw_payload_id in (:rawIds) order by " + orderExpr + " limit 15",
            String.class, Map.of("rawIds", rawPayloadIds));
      }
    } else if (versionId != null && cols.contains("data_version_id")) {
      writtenCount = count(query("select count(*) from " + outputTable + " t where t.data_version_id = :vid",
          Long.class, Map.of("vid", versionId)).getSingleResult());
      if (writtenCount > 0) {
        writtenPreview = rows(
            "select cast(" + previewExpr + " as text) from " + outputTable + " t where t.data_version_id = :vid order by " + orderExpr + " limit 15",
            String.class, Map.of("vid", versionId));
      }
    }

    // 2. Query matching existing records in target table (to explain skipped rows clearly)
    long existingCount = 0;
    List<String> existingPreview = List.of();
    var existingFilters = new LinkedHashMap<String, String>();

    if ("market_prices".equals(outputTable) && symbol != null && !symbol.isBlank()) {
      var secIds = rows("select cast(id as text) from securities where upper(symbol) = upper(:sym) order by id limit 2",
          String.class, Map.of("sym", symbol.trim()));
      if (secIds.size() == 1) {
        UUID securityId = UUID.fromString(secIds.getFirst());
        String interval = "QUOTE".equalsIgnoreCase(entityType) ? "snapshot" : "1d";
        existingFilters.put("security_id", securityId.toString());
        existingFilters.put("interval_code", interval);

        var params = new HashMap<String, Object>();
        params.put("secId", securityId);
        params.put("interval", interval);
        var clauses = new ArrayList<>(List.of("t.security_id = :secId", "t.interval_code = :interval"));
        if (isIsoDate(startDate) && isIsoDate(endDate)) {
          clauses.add("cast(t.price_timestamp at time zone 'Asia/Ho_Chi_Minh' as date) between cast(:sd as date) and cast(:ed as date)");
          params.put("sd", startDate);
          params.put("ed", endDate);
        }
        if (dataSourceId != null) {
          var dsClauses = new ArrayList<>(clauses);
          dsClauses.add("t.data_source_id = :dsId");
          var dsParams = new HashMap<>(params);
          dsParams.put("dsId", dataSourceId);
          existingCount = count(query("select count(*) from market_prices t where " + String.join(" and ", dsClauses),
              Long.class, dsParams).getSingleResult());
          if (existingCount > 0) {
            existingFilters.put("data_source_id", String.valueOf(dataSourceId));
            existingPreview = rows(
                "select cast(" + previewExpr + " as text) from market_prices t where " + String.join(" and ", dsClauses) + " order by " + orderExpr + " limit 15",
                String.class, dsParams);
          }
        }
        if (existingCount == 0) {
          existingCount = count(query("select count(*) from market_prices t where " + String.join(" and ", clauses),
              Long.class, params).getSingleResult());
          if (existingCount > 0) {
            existingPreview = rows(
                "select cast(" + previewExpr + " as text) from market_prices t where " + String.join(" and ", clauses) + " order by " + orderExpr + " limit 15",
                String.class, params);
          }
        }
      }
    } else if (cols.contains("security_id") && symbol != null && !symbol.isBlank()) {
      var secIds = rows("select cast(id as text) from securities where upper(symbol) = upper(:sym) order by id limit 2",
          String.class, Map.of("sym", symbol.trim()));
      if (secIds.size() == 1) {
        UUID securityId = UUID.fromString(secIds.getFirst());
        existingFilters.put("security_id", securityId.toString());
        if (dataSourceId != null && cols.contains("data_source_id")) {
          existingCount = count(query("select count(*) from " + outputTable + " t where t.security_id = :secId and t.data_source_id = :dsId",
              Long.class, Map.of("secId", securityId, "dsId", dataSourceId)).getSingleResult());
          if (existingCount > 0) {
            existingFilters.put("data_source_id", String.valueOf(dataSourceId));
            existingPreview = rows(
                "select cast(" + previewExpr + " as text) from " + outputTable + " t where t.security_id = :secId and t.data_source_id = :dsId order by " + orderExpr + " limit 15",
                String.class, Map.of("secId", securityId, "dsId", dataSourceId));
          }
        }
        if (existingCount == 0) {
          existingCount = count(query("select count(*) from " + outputTable + " t where t.security_id = :secId",
              Long.class, Map.of("secId", securityId)).getSingleResult());
          if (existingCount > 0) {
            existingPreview = rows(
                "select cast(" + previewExpr + " as text) from " + outputTable + " t where t.security_id = :secId order by " + orderExpr + " limit 15",
                String.class, Map.of("secId", securityId));
          }
        }
      }
    }

    return new StorageQueryOutcome(writtenCount, writtenPreview, existingCount, existingPreview, Map.copyOf(existingFilters));
  }

  private boolean isIsoDate(String value) {
    return value != null && value.matches("\\d{4}-\\d{2}-\\d{2}");
  }

  private String previewProjection(String table, List<String> cols) {
    List<String> picks = switch (table) {
      case "market_prices" -> List.of("id", "price_timestamp", "interval_code", "open_price", "high_price", "low_price", "close_price", "volume", "is_canonical", "data_version_id", "updated_at");
      case "index_prices" -> List.of("id", "price_timestamp", "interval_code", "close_value", "volume", "is_canonical", "data_version_id");
      case "financial_statements" -> List.of("id", "statement_type", "report_scope", "is_canonical", "is_current", "data_version_id", "created_at");
      case "financial_metrics" -> List.of("id", "as_of_date", "value", "is_canonical", "quality_status", "data_version_id");
      default -> cols.stream().filter(c -> !List.of("raw_text", "payload", "body").contains(c)).limit(8).toList();
    };
    var fields = picks.stream().filter(cols::contains)
        .map(c -> "'" + c + "',t.\"" + c + "\"").collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    if (cols.contains("security_id")) fields.add("'symbol',(select s.symbol from securities s where s.id=t.security_id)");
    if (cols.contains("data_source_id")) fields.add("'source_code',(select s.code from data_sources s where s.id=t.data_source_id)");
    if (cols.contains("metric_definition_id")) fields.add("'metric_code',(select d.code from metric_definitions d where d.id=t.metric_definition_id)");
    if (cols.contains("financial_period_id")) fields.add("'period_end',(select p.end_date from financial_periods p where p.id=t.financial_period_id)");
    return "jsonb_build_object(" + String.join(",", fields) + ")";
  }

  private String previewOrder(List<String> cols) {
    String time = List.of("price_timestamp", "as_of_date", "observed_at", "published_at", "created_at", "updated_at")
        .stream().filter(cols::contains).findFirst().orElse(null);
    return (time == null ? "" : "t." + time + " desc nulls last,") + (cols.contains("id") ? "t.id desc" : "1");
  }

  private <T> List<T> rows(String sql, Class<T> type, Map<String, ?> parameters) {
    List<?> results = query(sql, type, parameters).getResultList();
    return results.stream().map(type::cast).toList();
  }

  private Query query(String sql, Class<?> type, Map<String, ?> parameters) {
    var query = entities.createNativeQuery(sql, type);
    parameters.forEach(query::setParameter);
    return query;
  }

  private long count(Object value) {
    return ((Number) value).longValue();
  }
}
