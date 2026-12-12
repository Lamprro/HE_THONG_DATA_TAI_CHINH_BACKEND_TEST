package com.hethongdata.taichinh.repository.jpa.user;

import com.hethongdata.taichinh.entity.FinancialStatementEntity;
import com.hethongdata.taichinh.service.user.UserReadSupport;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserFinancialQueryRepository extends JpaRepository<FinancialStatementEntity, UUID>, UserReadOperations {
  String STATEMENTS = """
    from FinancialStatementEntity f join FinancialPeriodEntity p on p.id=f.financialPeriodId
    join DataSourceEntity d on d.id=f.dataSourceId join DataVersionEntity v on v.id=f.dataVersionId and v.status='ACTIVATED'
    where f.companyId=:company and f.isCurrent and f.isCanonical
    """;

  String FIELDS = """
    f.id as id,f.companyId as companyId,f.statementType as statementType,f.reportScope as reportScope,f.periodBasis as periodBasis,
    f.currency as currency,f.unitScale as unitScale,f.audited as audited,f.revisionNo as revision,f.isRestated as restated,
    p.fiscalYear as fiscalYear,p.periodType as periodType,p.startDate as periodStart,p.endDate as periodEnd,
    f.publishedAt as publishedAt,f.createdAt as storedAt,d.code as sourceCode,f.dataVersionId as versionId
    """;

  String LATEST = """
    left join lateral (
      select m.asOfDate as asOfDate,count(*) as candidates,
      case when count(*)=1 then min(m.value) end as value,
      case when count(*)=1 then min(m.valueText) end as valueText,
      case when count(*)=1 then min(m.qualityStatus) end as quality,
      case when count(*)=1 then min(m.calculationVersion) end as calculationVersion,
      case when count(*)=1 then min(ds.code) end as source
      from FinancialMetricEntity m left join DataSourceEntity ds on ds.id=m.dataSourceId
      where m.companyId=s.companyId and (m.securityId is null or m.securityId=s.id)
      and m.metricDefinitionId=d.id and m.isCanonical and m.qualityStatus in ('VALID','WARNING')
      and m.isDerived=:derived and m.asOfDate<=:asOf
      and ((m.dataVersionId is null and m.isDerived) or exists(select 1 from DataVersionEntity v where v.id=m.dataVersionId and v.status='ACTIVATED'))
      group by m.asOfDate order by m.asOfDate desc limit 1
    ) metric on 1=1
    """;

  String METRIC_FIELDS = """
    d.code as metricCode,d.name as metricName,d.unit as unit,metric.value as value,metric.valueText as valueText,:derived as derived,metric.calculationVersion as calculationVersion,
    metric.asOfDate as asOfDate,metric.source as sourceCode,metric.quality as qualityStatus,
    coalesce(metric.candidates,0) as candidateCount,
    case when metric.candidates>1 then 'AMBIGUOUS' when metric.candidates is null then 'MISSING' else 'AVAILABLE' end as metricState
    """;

  default UserReadSupport.Page<Map<String, Object>> queryStatements(
      UUID companyId, String statementType, String cycle, LocalDate from, LocalDate to,
      int page, int size, String note) {
    var args = new HashMap<String, Object>();
    args.put("company", companyId);
    args.put("from", from);
    args.put("to", to);
    String where = STATEMENTS + " and p.endDate>=:from and p.endDate<=:to";
    if (statementType != null) {
      where += " and f.statementType=:type";
      args.put("type", statementType);
    }
    if (cycle != null) {
      where += " and p.periodType=:period";
      args.put("period", cycle);
    }
    return page(
        "select " + FIELDS,
        where,
        "order by p.endDate desc,f.statementType,f.reportScope,f.id",
        args,
        page,
        size,
        100,
        note,
        "Period filters use period end, not publication date. Financial reports belong to the company, shared by its listings.");
  }

  default Map<String, Object> findPublishedReport(UUID companyId, UUID id) {
    var args = new HashMap<String, Object>();
    args.put("company", companyId);
    args.put("id", id);
    return one("select " + FIELDS + STATEMENTS + " and f.id=:id", args, "Published statement");
  }

  default List<Map<String, Object>> findStatementItems(UUID statementId) {
    return rows(
        "select itemCode as code,itemName as name,parentItemCode as parentCode,value as value,unit as unit,displayOrder as displayOrder,isTotal as total "
            + "from FinancialStatementItemEntity where financialStatementId=:id order by displayOrder nulls last,itemCode,id limit 2001",
        Map.of("id", statementId));
  }

  default UserReadSupport.Page<Map<String, Object>> queryDefinitions(int page, int size) {
    return page(
        "select code as code,name as name,category as category,description as description,formula as formula,unit as unit,higherIsBetter as higherIsBetter",
        "from MetricDefinitionEntity",
        "order by category,code,id",
        Map.of(),
        page,
        size,
        100,
        "Definitions do not guarantee that every metric has data for a security or period.");
  }

  default UserReadSupport.Page<Map<String, Object>> queryMetrics(
      UUID companyId, List<String> codes, Boolean derived, String cycle, LocalDate from, LocalDate to,
      int page, int size) {
    var args = new HashMap<String, Object>();
    args.put("company", companyId);
    args.put("from", from);
    args.put("to", to);
    String where = """
      from FinancialMetricEntity m join MetricDefinitionEntity d on d.id=m.metricDefinitionId
      left join FinancialPeriodEntity p on p.id=m.financialPeriodId left join DataSourceEntity s on s.id=m.dataSourceId
      where m.companyId=:company and m.isCanonical and m.qualityStatus in ('VALID','WARNING')
      and ((m.dataVersionId is null and m.isDerived) or exists(select 1 from DataVersionEntity v where v.id=m.dataVersionId and v.status='ACTIVATED'))
      and m.asOfDate>=:from and m.asOfDate<=:to
      """;
    if (codes != null && !codes.isEmpty()) {
      args.put("codes", codes);
      where += " and d.code in (:codes)";
    }
    if (derived != null) {
      where += " and m.isDerived=:derived";
      args.put("derived", derived);
    }
    if (cycle != null) {
      where += " and p.periodType=:period";
      args.put("period", cycle);
    }
    return page(
        """
        select m.id as id,d.code as code,d.name as name,d.category as category,d.unit as unit,m.asOfDate as asOfDate,m.value as value,m.valueText as valueText,
        m.isDerived as derived,m.calculationVersion as calculationVersion,m.qualityStatus as qualityStatus,s.code as sourceCode,
        p.periodType as periodType,p.endDate as periodEnd,m.dataVersionId as versionId,m.createdAt as storedAt
        """,
        where,
        "order by m.asOfDate desc,d.code,m.id",
        args,
        page,
        size,
        100,
        "Only canonical VALID/WARNING stored metrics. Provider observations and Java-derived calculations remain distinguishable.",
        "asOfDate is the stored metric date, not a verified public availability timestamp. No computation or model execution occurs on reads.");
  }

  default UserReadSupport.Page<Map<String, Object>> queryItems(
      UUID companyId, String statementType, int page, int size) {
    String from = "from (select distinct i.itemCode as code,i.itemName as name,i.unit as unit from FinancialStatementItemEntity i join FinancialStatementEntity f on f.id=i.financialStatementId join DataVersionEntity v on v.id=f.dataVersionId and v.status='ACTIVATED' where f.companyId=:company and f.isCurrent and f.isCanonical and f.statementType=:type) t";
    return page(
        "select t.code as code,t.name as name,t.unit as unit",
        from,
        "order by t.code,t.name,t.unit",
        Map.of("company", companyId, "type", statementType),
        page,
        size,
        100,
        "Item codes come from published reports for this company/type. Names and units can differ across periods.");
  }

  default List<Map<String, Object>> findMatrixPeriods(
      UUID companyId, String type, String cycle, String scope, LocalDate from, LocalDate to, int limit) {
    var args = new HashMap<String, Object>();
    args.put("company", companyId);
    args.put("type", type);
    args.put("from", from);
    args.put("to", to);
    args.put("limit", limit + 1);
    String filter = " and f.statementType=:type and p.endDate between :from and :to";
    if ("QUARTER".equals(cycle)) {
      filter += " and p.periodType in ('Q1','Q2','Q3','Q4')";
    } else {
      filter += " and p.periodType=:period";
      args.put("period", cycle);
    }
    if (scope != null) {
      filter += " and f.reportScope=:scope";
      args.put("scope", scope);
    }
    return rows(
        "select distinct p.id as id,p.fiscalYear as fiscalYear,p.periodType as periodType,p.startDate as periodStart,p.endDate as periodEnd "
            + STATEMENTS + filter + " order by p.endDate desc,p.id desc limit :limit",
        args);
  }

  default List<Map<String, Object>> findMatrixSeriesRows(
      UUID companyId, String type, String cycle, String scope, LocalDate from, LocalDate to,
      List<UUID> periodIds, List<String> codes) {
    var args = new HashMap<String, Object>();
    args.put("company", companyId);
    args.put("type", type);
    args.put("from", from);
    args.put("to", to);
    args.put("ids", periodIds);
    args.put("codes", codes);
    String filter = " and f.statementType=:type and p.endDate between :from and :to";
    if ("QUARTER".equals(cycle)) {
      filter += " and p.periodType in ('Q1','Q2','Q3','Q4')";
    } else {
      filter += " and p.periodType=:period";
      args.put("period", cycle);
    }
    if (scope != null) {
      filter += " and f.reportScope=:scope";
      args.put("scope", scope);
    }
    return rows(
        """
        select p.id as periodId,i.itemCode as code,i.itemName as name,i.unit as unit,i.value as value,
        f.id as statementId,f.reportScope as scope,f.periodBasis as basis,f.currency as currency,f.unitScale as unitScale,d.code as sourceCode,f.publishedAt as publishedAt
        """ + STATEMENTS.replace("where f.companyId", "join FinancialStatementItemEntity i on i.financialStatementId=f.id where f.companyId")
            + filter + " and p.id in (:ids) and i.itemCode in (:codes) order by p.endDate,p.id,i.itemCode,f.reportScope,f.id",
        args);
  }

  default List<Map<String, Object>> findReportingPeriods(UUID companyId) {
    return rows(
        "select p.id as id,p.fiscalYear as fiscalYear,p.periodType as periodType,p.startDate as periodStart,p.endDate as periodEnd,count(*) as reportCount "
            + STATEMENTS
            + " group by p.id,p.fiscalYear,p.periodType,p.startDate,p.endDate order by p.endDate desc,p.periodType,p.id limit 501",
        Map.of("company", companyId));
  }

  default Map<String, Object> findStatementLineage(UUID reportId) {
    return one(
        """
        select f.id as statementId,f.dataVersionId as versionId,v.status as versionStatus,v.activatedAt as activatedAt,
        d.code as sourceCode,d.name as sourceName,r.fetchedAt as sourceFetchedAt,
        case when lower(r.sourceUrl) like 'https://%' or lower(r.sourceUrl) like 'http://%' then r.sourceUrl end as sourceUrl,
        f.publishedAt as publishedAt,f.reportScope as reportScope,f.periodBasis as periodBasis,f.createdAt as storedAt
        from FinancialStatementEntity f join DataSourceEntity d on d.id=f.dataSourceId join DataVersionEntity v on v.id=f.dataVersionId
        left join RawPayloadEntity r on r.id=f.rawPayloadId where f.id=:id
        """,
        Map.of("id", reportId),
        "Statement source");
  }

  default Map<String, Object> findMetricLineage(UUID metricId, UUID companyId) {
    return one(
        """
        select m.id as id,m.companyId as companyId,m.securityId as observedSecurityId,
        d.code as code,d.name as name,d.category as category,d.description as description,d.formula as catalogFormula,d.unit as unit,d.higherIsBetter as higherIsBetter,
        m.value as value,m.valueText as valueText,m.asOfDate as asOfDate,m.isDerived as derived,
        m.calculationVersion as calculationVersion,m.qualityStatus as qualityStatus,m.createdAt as storedAt,
        p.fiscalYear as fiscalYear,p.periodType as periodType,p.startDate as periodStart,p.endDate as periodEnd,
        s.code as sourceCode,s.name as sourceName,m.dataVersionId as versionId,v.status as versionStatus,
        v.activatedAt as activatedAt,r.fetchedAt as sourceFetchedAt,r.sourceUrl as sourceUrl
        from FinancialMetricEntity m join MetricDefinitionEntity d on d.id=m.metricDefinitionId
        left join FinancialPeriodEntity p on p.id=m.financialPeriodId left join DataSourceEntity s on s.id=m.dataSourceId
        left join DataVersionEntity v on v.id=m.dataVersionId left join RawPayloadEntity r on r.id=m.rawPayloadId
        where m.id=:id and m.companyId=:company and m.isCanonical and m.qualityStatus in ('VALID','WARNING')
        and ((m.dataVersionId is null and m.isDerived) or v.status='ACTIVATED')
        """,
        Map.of("id", metricId, "company", companyId),
        "Published metric");
  }

  default void verifyMetricCode(String code) {
    one("select code as code from MetricDefinitionEntity where code=:metric", Map.of("metric", code), "Metric");
  }

  default UserReadSupport.Page<Map<String, Object>> screenMetrics(
      String search, String exchange, String industry, String metric, boolean derived, LocalDate asOf,
      BigDecimal min, BigDecimal max, String ordering, int page, int size, String note) {
    var params = new HashMap<String, Object>();
    params.put("search", search);
    params.put("metric", metric);
    params.put("derived", derived);
    params.put("asOf", asOf);
    String where = UserReadOperations.SECURITY_JOIN + "left join MetricDefinitionEntity d on d.code=:metric " + LATEST
        + "where s.isActive and c.isActive and (s.symbol ilike :search or c.legalName ilike :search or c.shortName ilike :search)";
    if (exchange != null && !exchange.isBlank()) {
      where += " and s.exchange=:exchange";
      params.put("exchange", exchange);
    }
    if (industry != null) {
      where += " and c.industryName=:industry";
      params.put("industry", industry);
    }
    if (min != null) {
      where += " and metric.value>=:min";
      params.put("min", min);
    }
    if (max != null) {
      where += " and metric.value<=:max";
      params.put("max", max);
    }
    return page(
        "select " + UserReadOperations.SECURITY_FIELDS + "," + METRIC_FIELDS,
        where,
        "order by " + ordering + "s.symbol,s.exchange,s.id",
        params,
        page,
        size,
        100,
        note,
        "Only active tracked listings are screened. Missing or ambiguous values do not pass numeric bounds.");
  }

  default List<Map<String, Object>> findMetricDefinitionsByCodes(List<String> codes) {
    return rows("select code as code,name as name,category as category,unit as unit from MetricDefinitionEntity where code in (:codes) order by code", Map.of("codes", codes));
  }

  default List<Map<String, Object>> findSecurityMetricRows(List<UUID> securityIds, List<String> codes, boolean derived, LocalDate asOf) {
    var params = new HashMap<String, Object>();
    params.put("ids", securityIds);
    params.put("codes", codes);
    params.put("derived", derived);
    params.put("asOf", asOf);
    return rows(
        "select s.id as securityId," + METRIC_FIELDS + UserReadOperations.SECURITY_JOIN
            + "join MetricDefinitionEntity d on d.code in (:codes) " + LATEST
            + "where s.id in (:ids) order by s.symbol,s.exchange,d.code",
        params);
  }
}
