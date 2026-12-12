package com.hethongdata.taichinh.repository.jpa.admin;

import java.time.Instant;
import com.hethongdata.taichinh.entity.admin.AdminCommandEntity;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AdminConsoleQueryRepository extends JpaRepository<AdminCommandEntity, UUID> {
  @Query(value = """
      select is_active,count(*) from ingestion_jobs group by is_active
      """, nativeQuery = true)
  List<Object[]> jobCounts();

  @Query(value = """
      select status,count(*) from admin_commands group by status
      """, nativeQuery = true)
  List<Object[]> commandCounts();

  @Query(value = """
      select status,count(*) from ingestion_runs group by status
      """, nativeQuery = true)
  List<Object[]> runCounts();

  @Query(value = """
      select data_domain,status,count(*) from data_versions group by data_domain,status
      """, nativeQuery = true)
  List<Object[]> versionCounts();

  @Query(value = """
      select validation_target,result_status,count(*) from validation_results group by validation_target,result_status
      """, nativeQuery = true)
  List<Object[]> validationCounts();

  @Query(value = """
      select id,title,cast(extract(epoch from published_at)*1000000 as bigint) from news_articles where id in (:ids)
      """, nativeQuery = true)
  List<Object[]> articleTitles(@Param("ids") List<UUID> ids);

  @Query(value = """
      select true
      """, nativeQuery = true)
  boolean databaseUp();

  @Query(value = """
      select column_name from information_schema.columns where table_schema=current_schema() and table_name=:name order by ordinal_position
      """, nativeQuery = true)
  List<String> columns(@Param("name") String name);

  @Query(value = """
      select column_name from information_schema.columns where table_schema=current_schema()
      and table_name=:name and column_name in (:visible)
      and data_type not in ('json','jsonb','bytea','ARRAY','USER-DEFINED') order by ordinal_position
      """, nativeQuery = true)
  List<String> searchableColumns(@Param("name") String name, @Param("visible") List<String> visible);

  String RUN_DETAIL = """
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

  String VERSION_DETAIL = """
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

  @Query(value = RUN_DETAIL + "where r.id=:runId", nativeQuery = true)
  Optional<String> findRunDetailJson(@Param("runId") UUID runId);

  @Query(value = RUN_DETAIL + "where r.metadata->>'sourceVersionId'=cast(:versionId as text) order by r.started_at desc nulls last,r.id desc limit 20", nativeQuery = true)
  List<String> findBuildRunDetailJsons(@Param("versionId") UUID versionId);

  @Query(value = VERSION_DETAIL + "where v.ingestion_run_id=:runId order by v.created_at desc,v.id desc", nativeQuery = true)
  List<String> findVersionJsonsByRun(@Param("runId") UUID runId);

  @Query(value = VERSION_DETAIL + "where v.id=:id", nativeQuery = true)
  Optional<String> findVersionJsonById(@Param("id") UUID id);

  @Query(value = """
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
      """, nativeQuery = true)
  List<String> findRawPayloadMetaJsons(@Param("runId") UUID runId);

  @Query(value = """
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
      """, nativeQuery = true)
  List<String> findValidationResultJsons(@Param("runId") UUID runId);

  @Query(value = """
      select id from securities where upper(symbol)=upper(:symbol) order by id limit 2
      """, nativeQuery = true)
  List<UUID> securityIds(@Param("symbol") String symbol);

  // Only the service-approved fields can leave the database. Dataset names are static.
  String VISIBLE = """
      select cast((select jsonb_object_agg(k,v) from jsonb_each(to_jsonb(t)) as fields(k,v)
                   where k in (:visible))
      """;
  String SEARCH = """
        and (:search = '' or exists (
          select 1 from jsonb_each_text(to_jsonb(t)) as fields(k,v)
          where k in (:searchable) and strpos(lower(v),lower(:search)) > 0)
      """;

  String INGESTION_RUNS_ROWS = """
      from ingestion_runs t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:ingestionJobId as uuid) is null or t.ingestion_job_id=:ingestionJobId)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
        and (:statuses='' or t.status = any(string_to_array(:statuses, ',')))
      """ + SEARCH + """
        or strpos(lower(t.request_query_params->>'symbol'),lower(:search))>0
          or strpos(lower(t.request_query_params->>'operation'),lower(:search))>0)
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id),
          'skipped_count',case when (t.metadata->>'skipped') ~ '^[0-9]+$' then cast(t.metadata->>'skipped' as bigint) end,
          'source_version_id',t.metadata->>'sourceVersionId') as text)
      """ + INGESTION_RUNS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + INGESTION_RUNS_ROWS, nativeQuery = true)
  Page<String> browseIngestionRuns(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("ingestionJobId") UUID ingestionJobId,
      @Param("dataSourceId") Long dataSourceId,
      @Param("statuses") String statuses,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String RAW_PAYLOADS_ROWS = """
      from raw_payloads t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:securityId as uuid) is null or t.security_id=:securityId)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
        and (cast(:ingestionRunId as uuid) is null or t.ingestion_run_id=:ingestionRunId)
      """ + SEARCH + """
        or t.security_id in (select id from securities where strpos(lower(symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text)
      """ + RAW_PAYLOADS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + RAW_PAYLOADS_ROWS, nativeQuery = true)
  Page<String> browseRawPayloads(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("securityId") UUID securityId,
      @Param("dataSourceId") Long dataSourceId,
      @Param("ingestionRunId") UUID ingestionRunId,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String VALIDATION_RESULTS_ROWS = """
      from validation_results t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:rawPayloadId as uuid) is null or t.raw_payload_id=:rawPayloadId)
        and (cast(:validationTarget as varchar) is null or t.validation_target=:validationTarget)
        and (cast(:llmRunId as uuid) is null or t.llm_run_id=:llmRunId)
        and (cast(:ruleCode as varchar) is null or t.rule_code=:ruleCode)
        and (cast(:severity as varchar) is null or t.severity=:severity)
        and (cast(:handlingStatus as varchar) is null or t.handling_status=:handlingStatus)
        and (cast(:resultStatus as varchar) is null or t.result_status=:resultStatus)
        and (cast(:ingestionRunId as uuid) is null or t.ingestion_run_id=:ingestionRunId)
        and (:statuses='' or t.result_status = any(string_to_array(:statuses, ',')))
      """ + SEARCH + """
        or t.raw_payload_id in (select id from raw_payloads where strpos(lower(source_symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select coalesce(p.source_symbol, r.request_query_params->>'symbol') from raw_payloads p left join ingestion_runs r on r.id=t.ingestion_run_id where p.id=t.raw_payload_id)) as text)
      """ + VALIDATION_RESULTS_ROWS + " order by t.checked_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + VALIDATION_RESULTS_ROWS, nativeQuery = true)
  Page<String> browseValidationResults(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("rawPayloadId") UUID rawPayloadId,
      @Param("validationTarget") String validationTarget,
      @Param("llmRunId") UUID llmRunId,
      @Param("ruleCode") String ruleCode,
      @Param("severity") String severity,
      @Param("handlingStatus") String handlingStatus,
      @Param("resultStatus") String resultStatus,
      @Param("ingestionRunId") UUID ingestionRunId,
      @Param("statuses") String statuses,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String VALIDATION_RULES_ROWS = """
      from validation_rules t
      where (cast(:id as int8) is null or t.id=:id)
        and (cast(:isActive as bool) is null or t.is_active=:isActive)
        and (cast(:dataDomain as varchar) is null or t.data_domain=:dataDomain)
        and (cast(:severity as varchar) is null or t.severity=:severity)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       as text)
      """ + VALIDATION_RULES_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + VALIDATION_RULES_ROWS, nativeQuery = true)
  Page<String> browseValidationRules(@Param("visible") List<String> visible,
      @Param("id") Long id,
      @Param("isActive") Boolean isActive,
      @Param("dataDomain") String dataDomain,
      @Param("severity") String severity,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String DATA_VERSIONS_ROWS = """
      from data_versions t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:dataDomain as varchar) is null or t.data_domain=:dataDomain)
        and (cast(:ingestionRunId as uuid) is null or t.ingestion_run_id=:ingestionRunId)
        and (:statuses='' or t.status = any(string_to_array(:statuses, ',')))
      """ + SEARCH + """
        or t.ingestion_run_id in (select ingestion_run_id from raw_payloads where strpos(lower(source_symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select coalesce(max(p.source_symbol), max(r.request_query_params->>'symbol')) from raw_payloads p left join ingestion_runs r on r.id=t.ingestion_run_id where p.ingestion_run_id=t.ingestion_run_id),
          'build_run_id',(select cast(r.id as text) from ingestion_runs r where r.metadata->>'sourceVersionId'=cast(t.id as text) order by r.started_at desc nulls last, r.id desc limit 1),
          'build_inserted',(select r.inserted_count from ingestion_runs r where r.metadata->>'sourceVersionId'=cast(t.id as text) order by r.started_at desc nulls last, r.id desc limit 1),
          'build_updated',(select r.updated_count from ingestion_runs r where r.metadata->>'sourceVersionId'=cast(t.id as text) order by r.started_at desc nulls last, r.id desc limit 1),
          'build_skipped',(select case when (r.metadata->>'skipped') ~ '^[0-9]+$' then cast(r.metadata->>'skipped' as bigint) end from ingestion_runs r where r.metadata->>'sourceVersionId'=cast(t.id as text) order by r.started_at desc nulls last, r.id desc limit 1)) as text)
      """ + DATA_VERSIONS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + DATA_VERSIONS_ROWS, nativeQuery = true)
  Page<String> browseDataVersions(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("dataDomain") String dataDomain,
      @Param("ingestionRunId") UUID ingestionRunId,
      @Param("statuses") String statuses,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String MARKET_PRICES_ROWS = """
      from market_prices t
      where (cast(:id as int8) is null or t.id=:id)
        and (cast(:rawPayloadId as uuid) is null or t.raw_payload_id=:rawPayloadId)
        and (cast(:dataVersionId as uuid) is null or t.data_version_id=:dataVersionId)
        and (cast(:isCanonical as bool) is null or t.is_canonical=:isCanonical)
        and (cast(:securityId as uuid) is null or t.security_id=:securityId)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
        and (cast(:intervalCode as varchar) is null or t.interval_code=:intervalCode)
      """ + SEARCH + """
        or t.security_id in (select id from securities where strpos(lower(symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text)
      """ + MARKET_PRICES_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + MARKET_PRICES_ROWS, nativeQuery = true)
  Page<String> browseMarketPrices(@Param("visible") List<String> visible,
      @Param("id") Long id,
      @Param("rawPayloadId") UUID rawPayloadId,
      @Param("dataVersionId") UUID dataVersionId,
      @Param("isCanonical") Boolean isCanonical,
      @Param("securityId") UUID securityId,
      @Param("dataSourceId") Long dataSourceId,
      @Param("intervalCode") String intervalCode,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text) from market_prices t
      where t.data_version_id=:version
      order by t.price_timestamp desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from market_prices t where t.data_version_id=:version
      """, nativeQuery = true)
  Page<String> writtenMarketPrices(@Param("visible") List<String> visible,
      @Param("version") UUID version, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text) from market_prices t
      where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source) and t.interval_code=:intervalCode
        and (cast(:startDate as date) is null or cast(t.price_timestamp at time zone 'Asia/Ho_Chi_Minh' as date) between cast(:startDate as date) and cast(:endDate as date))
      order by t.price_timestamp desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from market_prices t where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source) and t.interval_code=:intervalCode
        and (cast(:startDate as date) is null or cast(t.price_timestamp at time zone 'Asia/Ho_Chi_Minh' as date) between cast(:startDate as date) and cast(:endDate as date))
      """, nativeQuery = true)
  Page<String> existingMarketPrices(@Param("visible") List<String> visible,
      @Param("security") UUID security, @Param("source") Long source,
      @Param("intervalCode") String intervalCode, @Param("startDate") String startDate, @Param("endDate") String endDate, Pageable page);

  String FINANCIAL_STATEMENTS_ROWS = """
      from financial_statements t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:rawPayloadId as uuid) is null or t.raw_payload_id=:rawPayloadId)
        and (cast(:dataVersionId as uuid) is null or t.data_version_id=:dataVersionId)
        and (cast(:isCanonical as bool) is null or t.is_canonical=:isCanonical)
        and (cast(:isCurrent as bool) is null or t.is_current=:isCurrent)
        and (cast(:securityId as uuid) is null or t.security_id=:securityId)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
        and (cast(:reportScope as varchar) is null or t.report_scope=:reportScope)
      """ + SEARCH + """
        or t.security_id in (select id from securities where strpos(lower(symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'company_name',(select c.legal_name from companies c where c.id=t.company_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id),
          'period_end',(select p.end_date from financial_periods p where p.id=t.financial_period_id)) as text)
      """ + FINANCIAL_STATEMENTS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + FINANCIAL_STATEMENTS_ROWS, nativeQuery = true)
  Page<String> browseFinancialStatements(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("rawPayloadId") UUID rawPayloadId,
      @Param("dataVersionId") UUID dataVersionId,
      @Param("isCanonical") Boolean isCanonical,
      @Param("isCurrent") Boolean isCurrent,
      @Param("securityId") UUID securityId,
      @Param("dataSourceId") Long dataSourceId,
      @Param("reportScope") String reportScope,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'company_name',(select c.legal_name from companies c where c.id=t.company_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id),
          'period_end',(select p.end_date from financial_periods p where p.id=t.financial_period_id)) as text) from financial_statements t
      where t.data_version_id=:version
      order by t.published_at desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from financial_statements t where t.data_version_id=:version
      """, nativeQuery = true)
  Page<String> writtenFinancialStatements(@Param("visible") List<String> visible,
      @Param("version") UUID version, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'company_name',(select c.legal_name from companies c where c.id=t.company_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id),
          'period_end',(select p.end_date from financial_periods p where p.id=t.financial_period_id)) as text) from financial_statements t
      where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source)
      order by t.published_at desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from financial_statements t where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source)
      """, nativeQuery = true)
  Page<String> existingFinancialStatements(@Param("visible") List<String> visible,
      @Param("security") UUID security, @Param("source") Long source, Pageable page);

  String FINANCIAL_STATEMENT_ITEMS_ROWS = """
      from financial_statement_items t
      where (cast(:id as uuid) is null or t.id=:id)
      """ + SEARCH + """
        or t.financial_statement_id in (select f.id from financial_statements f join securities s on s.id=f.security_id where strpos(lower(s.symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from financial_statements f join securities s on s.id=f.security_id where f.id=t.financial_statement_id),
          'period_end',(select p.end_date from financial_statements f join financial_periods p on p.id=f.financial_period_id where f.id=t.financial_statement_id),
          'statement_type',(select f.statement_type from financial_statements f where f.id=t.financial_statement_id)) as text)
      """ + FINANCIAL_STATEMENT_ITEMS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + FINANCIAL_STATEMENT_ITEMS_ROWS, nativeQuery = true)
  Page<String> browseFinancialStatementItems(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String FINANCIAL_PERIODS_ROWS = """
      from financial_periods t
      where (cast(:id as uuid) is null or t.id=:id)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       as text)
      """ + FINANCIAL_PERIODS_ROWS + " order by t.id desc",
      countQuery = "select count(*)" + FINANCIAL_PERIODS_ROWS, nativeQuery = true)
  Page<String> browseFinancialPeriods(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String FINANCIAL_METRICS_ROWS = """
      from financial_metrics t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:rawPayloadId as uuid) is null or t.raw_payload_id=:rawPayloadId)
        and (cast(:dataVersionId as uuid) is null or t.data_version_id=:dataVersionId)
        and (cast(:isCanonical as bool) is null or t.is_canonical=:isCanonical)
        and (cast(:securityId as uuid) is null or t.security_id=:securityId)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
      """ + SEARCH + """
        or t.security_id in (select id from securities where strpos(lower(symbol),lower(:search))>0)
          or t.metric_definition_id in (select id from metric_definitions where strpos(lower(code),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'company_name',(select c.legal_name from companies c where c.id=t.company_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id),
          'metric_code',(select d.code from metric_definitions d where d.id=t.metric_definition_id),
          'period_end',(select p.end_date from financial_periods p where p.id=t.financial_period_id)) as text)
      """ + FINANCIAL_METRICS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + FINANCIAL_METRICS_ROWS, nativeQuery = true)
  Page<String> browseFinancialMetrics(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("rawPayloadId") UUID rawPayloadId,
      @Param("dataVersionId") UUID dataVersionId,
      @Param("isCanonical") Boolean isCanonical,
      @Param("securityId") UUID securityId,
      @Param("dataSourceId") Long dataSourceId,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'company_name',(select c.legal_name from companies c where c.id=t.company_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id),
          'metric_code',(select d.code from metric_definitions d where d.id=t.metric_definition_id),
          'period_end',(select p.end_date from financial_periods p where p.id=t.financial_period_id)) as text) from financial_metrics t
      where t.data_version_id=:version
      order by t.as_of_date desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from financial_metrics t where t.data_version_id=:version
      """, nativeQuery = true)
  Page<String> writtenFinancialMetrics(@Param("visible") List<String> visible,
      @Param("version") UUID version, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'company_name',(select c.legal_name from companies c where c.id=t.company_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id),
          'metric_code',(select d.code from metric_definitions d where d.id=t.metric_definition_id),
          'period_end',(select p.end_date from financial_periods p where p.id=t.financial_period_id)) as text) from financial_metrics t
      where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source)
      order by t.as_of_date desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from financial_metrics t where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source)
      """, nativeQuery = true)
  Page<String> existingFinancialMetrics(@Param("visible") List<String> visible,
      @Param("security") UUID security, @Param("source") Long source, Pageable page);

  String METRIC_DEFINITIONS_ROWS = """
      from metric_definitions t
      where (cast(:id as int8) is null or t.id=:id)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       as text)
      """ + METRIC_DEFINITIONS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + METRIC_DEFINITIONS_ROWS, nativeQuery = true)
  Page<String> browseMetricDefinitions(@Param("visible") List<String> visible,
      @Param("id") Long id,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String MARKET_INDICES_ROWS = """
      from market_indices t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:isActive as bool) is null or t.is_active=:isActive)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       as text)
      """ + MARKET_INDICES_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + MARKET_INDICES_ROWS, nativeQuery = true)
  Page<String> browseMarketIndices(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("isActive") Boolean isActive,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String INDEX_PRICES_ROWS = """
      from index_prices t
      where (cast(:id as int8) is null or t.id=:id)
        and (cast(:rawPayloadId as uuid) is null or t.raw_payload_id=:rawPayloadId)
        and (cast(:dataVersionId as uuid) is null or t.data_version_id=:dataVersionId)
        and (cast(:isCanonical as bool) is null or t.is_canonical=:isCanonical)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
        and (cast(:intervalCode as varchar) is null or t.interval_code=:intervalCode)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text)
      """ + INDEX_PRICES_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + INDEX_PRICES_ROWS, nativeQuery = true)
  Page<String> browseIndexPrices(@Param("visible") List<String> visible,
      @Param("id") Long id,
      @Param("rawPayloadId") UUID rawPayloadId,
      @Param("dataVersionId") UUID dataVersionId,
      @Param("isCanonical") Boolean isCanonical,
      @Param("dataSourceId") Long dataSourceId,
      @Param("intervalCode") String intervalCode,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text) from index_prices t
      where t.data_version_id=:version
      order by t.price_timestamp desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from index_prices t where t.data_version_id=:version
      """, nativeQuery = true)
  Page<String> writtenIndexPrices(@Param("visible") List<String> visible,
      @Param("version") UUID version, Pageable page);

  String SECURITY_INDEX_MEMBERSHIPS_ROWS = """
      from security_index_memberships t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:securityId as uuid) is null or t.security_id=:securityId)
      """ + SEARCH + """
        or t.security_id in (select id from securities where strpos(lower(symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id)) as text)
      """ + SECURITY_INDEX_MEMBERSHIPS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + SECURITY_INDEX_MEMBERSHIPS_ROWS, nativeQuery = true)
  Page<String> browseSecurityIndexMemberships(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("securityId") UUID securityId,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id)) as text) from security_index_memberships t
      where t.security_id=:security
      order by t.created_at desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from security_index_memberships t where t.security_id=:security
      """, nativeQuery = true)
  Page<String> existingSecurityIndexMemberships(@Param("visible") List<String> visible,
      @Param("security") UUID security, Pageable page);

  String MACRO_SERIES_ROWS = """
      from macro_series t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:isActive as bool) is null or t.is_active=:isActive)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text)
      """ + MACRO_SERIES_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + MACRO_SERIES_ROWS, nativeQuery = true)
  Page<String> browseMacroSeries(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("isActive") Boolean isActive,
      @Param("dataSourceId") Long dataSourceId,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String MACRO_OBSERVATIONS_ROWS = """
      from macro_observations t
      where (cast(:id as int8) is null or t.id=:id)
        and (cast(:rawPayloadId as uuid) is null or t.raw_payload_id=:rawPayloadId)
        and (cast(:dataVersionId as uuid) is null or t.data_version_id=:dataVersionId)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       as text)
      """ + MACRO_OBSERVATIONS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + MACRO_OBSERVATIONS_ROWS, nativeQuery = true)
  Page<String> browseMacroObservations(@Param("visible") List<String> visible,
      @Param("id") Long id,
      @Param("rawPayloadId") UUID rawPayloadId,
      @Param("dataVersionId") UUID dataVersionId,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  @Query(value = VISIBLE + """
       as text) from macro_observations t
      where t.data_version_id=:version
      order by t.created_at desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from macro_observations t where t.data_version_id=:version
      """, nativeQuery = true)
  Page<String> writtenMacroObservations(@Param("visible") List<String> visible,
      @Param("version") UUID version, Pageable page);

  String NEWS_ARTICLES_ROWS = """
      from news_articles t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:rawPayloadId as uuid) is null or t.raw_payload_id=:rawPayloadId)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text)
      """ + NEWS_ARTICLES_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + NEWS_ARTICLES_ROWS, nativeQuery = true)
  Page<String> browseNewsArticles(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("rawPayloadId") UUID rawPayloadId,
      @Param("dataSourceId") Long dataSourceId,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text) from news_articles t
      where t.raw_payload_id in (:rawIds)
      order by t.published_at desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from news_articles t where t.raw_payload_id in (:rawIds)
      """, nativeQuery = true)
  Page<String> writtenNewsArticles(@Param("visible") List<String> visible,
      @Param("rawIds") List<UUID> rawIds, Pageable page);

  String LLM_RUNS_ROWS = """
      from llm_runs t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:securityId as uuid) is null or t.security_id=:securityId)
        and (:statuses='' or t.status = any(string_to_array(:statuses, ',')))
      """ + SEARCH + """
        or t.security_id in (select id from securities where strpos(lower(symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'company_name',(select c.legal_name from companies c where c.id=t.company_id)) as text)
      """ + LLM_RUNS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + LLM_RUNS_ROWS, nativeQuery = true)
  Page<String> browseLlmRuns(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("securityId") UUID securityId,
      @Param("statuses") String statuses,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String LLM_RUN_ATTEMPTS_ROWS = """
      from llm_run_attempts t
      where (cast(:id as text) is null or to_jsonb(t)->>'id'=:id)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       as text)
      """ + LLM_RUN_ATTEMPTS_ROWS + " order by to_jsonb(t)->>'created_at' desc nulls last,cast(to_jsonb(t) as text)",
      countQuery = "select count(*)" + LLM_RUN_ATTEMPTS_ROWS, nativeQuery = true)
  Page<String> browseLlmRunAttempts(@Param("visible") List<String> visible,
      @Param("id") String id,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String LLM_VALIDATION_ROUNDS_ROWS = """
      from llm_validation_rounds t
      where (cast(:id as text) is null or to_jsonb(t)->>'id'=:id)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       as text)
      """ + LLM_VALIDATION_ROUNDS_ROWS + " order by to_jsonb(t)->>'created_at' desc nulls last,cast(to_jsonb(t) as text)",
      countQuery = "select count(*)" + LLM_VALIDATION_ROUNDS_ROWS, nativeQuery = true)
  Page<String> browseLlmValidationRounds(@Param("visible") List<String> visible,
      @Param("id") String id,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String LLM_RESULTS_ROWS = """
      from llm_results t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:llmRunId as uuid) is null or t.llm_run_id=:llmRunId)
        and (cast(:isCurrent as bool) is null or t.is_current=:isCurrent)
        and (cast(:securityId as uuid) is null or t.security_id=:securityId)
      """ + SEARCH + """
        or t.security_id in (select id from securities where strpos(lower(symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'company_name',(select c.legal_name from companies c where c.id=t.company_id)) as text)
      """ + LLM_RESULTS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + LLM_RESULTS_ROWS, nativeQuery = true)
  Page<String> browseLlmResults(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("llmRunId") UUID llmRunId,
      @Param("isCurrent") Boolean isCurrent,
      @Param("securityId") UUID securityId,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String LLM_PROMPT_TEMPLATES_ROWS = """
      from llm_prompt_templates t
      where (cast(:id as uuid) is null or t.id=:id)
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       as text)
      """ + LLM_PROMPT_TEMPLATES_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + LLM_PROMPT_TEMPLATES_ROWS, nativeQuery = true)
  Page<String> browseLlmPromptTemplates(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  String SECURITY_FOREIGN_OBSERVATIONS_ROWS = """
      from security_foreign_observations t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:rawPayloadId as uuid) is null or t.raw_payload_id=:rawPayloadId)
        and (cast(:dataVersionId as uuid) is null or t.data_version_id=:dataVersionId)
        and (cast(:isCanonical as bool) is null or t.is_canonical=:isCanonical)
        and (cast(:securityId as uuid) is null or t.security_id=:securityId)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
      """ + SEARCH + """
        or t.security_id in (select id from securities where strpos(lower(symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text)
      """ + SECURITY_FOREIGN_OBSERVATIONS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + SECURITY_FOREIGN_OBSERVATIONS_ROWS, nativeQuery = true)
  Page<String> browseSecurityForeignObservations(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("rawPayloadId") UUID rawPayloadId,
      @Param("dataVersionId") UUID dataVersionId,
      @Param("isCanonical") Boolean isCanonical,
      @Param("securityId") UUID securityId,
      @Param("dataSourceId") Long dataSourceId,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text) from security_foreign_observations t
      where t.data_version_id=:version
      order by t.created_at desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from security_foreign_observations t where t.data_version_id=:version
      """, nativeQuery = true)
  Page<String> writtenSecurityForeignObservations(@Param("visible") List<String> visible,
      @Param("version") UUID version, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text) from security_foreign_observations t
      where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source)
      order by t.created_at desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from security_foreign_observations t where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source)
      """, nativeQuery = true)
  Page<String> existingSecurityForeignObservations(@Param("visible") List<String> visible,
      @Param("security") UUID security, @Param("source") Long source, Pageable page);

  String SECURITY_REFERENCE_OBSERVATIONS_ROWS = """
      from security_reference_observations t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:rawPayloadId as uuid) is null or t.raw_payload_id=:rawPayloadId)
        and (cast(:dataVersionId as uuid) is null or t.data_version_id=:dataVersionId)
        and (cast(:securityId as uuid) is null or t.security_id=:securityId)
        and (cast(:dataSourceId as int8) is null or t.data_source_id=:dataSourceId)
      """ + SEARCH + """
        or t.security_id in (select id from securities where strpos(lower(symbol),lower(:search))>0))
        """;
  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text)
      """ + SECURITY_REFERENCE_OBSERVATIONS_ROWS + " order by t.observed_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + SECURITY_REFERENCE_OBSERVATIONS_ROWS, nativeQuery = true)
  Page<String> browseSecurityReferenceObservations(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("rawPayloadId") UUID rawPayloadId,
      @Param("dataVersionId") UUID dataVersionId,
      @Param("securityId") UUID securityId,
      @Param("dataSourceId") Long dataSourceId,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text) from security_reference_observations t
      where t.data_version_id=:version
      order by t.observed_at desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from security_reference_observations t where t.data_version_id=:version
      """, nativeQuery = true)
  Page<String> writtenSecurityReferenceObservations(@Param("visible") List<String> visible,
      @Param("version") UUID version, Pageable page);

  @Query(value = VISIBLE + """
       || jsonb_build_object(
          'symbol',(select s.symbol from securities s where s.id=t.security_id),
          'source_code',(select s.code from data_sources s where s.id=t.data_source_id)) as text) from security_reference_observations t
      where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source)
      order by t.observed_at desc nulls last,t.id desc
      """, countQuery = """
      select count(*) from security_reference_observations t where t.security_id=:security and (cast(:source as bigint) is null or t.data_source_id=:source)
      """, nativeQuery = true)
  Page<String> existingSecurityReferenceObservations(@Param("visible") List<String> visible,
      @Param("security") UUID security, @Param("source") Long source, Pageable page);

  String ADMIN_COMMANDS_ROWS = """
      from admin_commands t
      where (cast(:id as uuid) is null or t.id=:id)
        and (cast(:action as varchar) is null or t.action=:action)
        and (cast(:parentCommandId as uuid) is null or t.parent_command_id=:parentCommandId)
        and (:statuses='' or t.status = any(string_to_array(:statuses, ',')))
      """ + SEARCH + """
        )
        """;
  @Query(value = VISIBLE + """
       as text)
      """ + ADMIN_COMMANDS_ROWS + " order by t.created_at desc nulls last,t.id desc",
      countQuery = "select count(*)" + ADMIN_COMMANDS_ROWS, nativeQuery = true)
  Page<String> browseAdminCommands(@Param("visible") List<String> visible,
      @Param("id") UUID id,
      @Param("action") String action,
      @Param("parentCommandId") UUID parentCommandId,
      @Param("statuses") String statuses,
      @Param("search") String search, @Param("searchable") List<String> searchable, Pageable page);

    interface RunRow {
        UUID getId();
        UUID getIngestionJobId();
        Long getDataSourceId();
        String getSourceCode();
        String getStatus();
        Instant getStartedAt();
        Integer getFetchedCount();
        Integer getInsertedCount();
        Integer getUpdatedCount();
        Long getSkippedCount();
        Integer getErrorCount();
        String getSymbol();
    }

    String RUN_HISTORY_FILTER = """
            where (cast(:ingestionJobId as uuid) is null or t.ingestion_job_id = :ingestionJobId) and
              (:status = '' or t.status = :status) and
              (:search = '' or strpos(lower(concat_ws(' ', t.id, t.ingestion_job_id, t.request_query_params->>'symbol', t.request_query_params->>'operation', t.error_message, t.trigger_type, t.status)), lower(:search)) > 0)
            """;

    @Query(value = """
            select t.id as "id", t.ingestion_job_id as "ingestionJobId",
                   t.data_source_id as "dataSourceId", ds.code as "sourceCode",
                   t.status as "status", t.started_at as "startedAt",
                   t.fetched_count as "fetchedCount", t.inserted_count as "insertedCount",
                   t.updated_count as "updatedCount", case when (t.metadata->>'skipped') ~ '^[0-9]+$' then cast(t.metadata->>'skipped' as bigint) end as "skippedCount",
                   t.error_count as "errorCount", t.request_query_params->>'symbol' as "symbol"
            from ingestion_runs t
            left join data_sources ds on ds.id = t.data_source_id
            """ + RUN_HISTORY_FILTER + " order by t.started_at desc nulls last, t.id desc",
            countQuery = "select count(*) from ingestion_runs t " + RUN_HISTORY_FILTER, nativeQuery = true)
    Page<RunRow> findRunHistory(
            @Param("ingestionJobId") UUID ingestionJobId, @Param("status") String status,
            @Param("search") String search, Pageable pageable);
}
