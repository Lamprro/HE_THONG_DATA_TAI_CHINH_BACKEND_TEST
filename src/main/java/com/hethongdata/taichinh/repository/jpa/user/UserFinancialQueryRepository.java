package com.hethongdata.taichinh.repository.jpa.user;

import com.hethongdata.taichinh.entity.FinancialStatementEntity;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserFinancialQueryRepository extends JpaRepository<FinancialStatementEntity, UUID> {

    @Query(value = """
        SELECT f.id as id, f.companyId as companyId, f.statementType as statementType,
            f.reportScope as reportScope, f.periodBasis as periodBasis, f.currency as currency,
            f.unitScale as unitScale, f.audited as audited, f.revisionNo as revision,
            f.isRestated as restated, p.fiscalYear as fiscalYear, p.periodType as periodType,
            p.startDate as periodStart, p.endDate as periodEnd, f.publishedAt as publishedAt,
            f.createdAt as storedAt, d.code as sourceCode, f.dataVersionId as versionId
        FROM FinancialStatementEntity f
        JOIN FinancialPeriodEntity p on p.id = f.financialPeriodId
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE f.companyId = :company
          AND f.isCurrent
          AND f.isCanonical
          AND p.endDate >= :from
          AND p.endDate <= :to
          AND (:type is null or f.statementType = :type)
          AND (:period is null or p.periodType = :period)
        ORDER BY p.endDate desc, f.statementType, f.reportScope, f.id
        """, countQuery = """
        SELECT count(*)
        FROM FinancialStatementEntity f
        JOIN FinancialPeriodEntity p on p.id = f.financialPeriodId
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE f.companyId = :company
          AND f.isCurrent
          AND f.isCanonical
          AND p.endDate >= :from
          AND p.endDate <= :to
          AND (:type is null or f.statementType = :type)
          AND (:period is null or p.periodType = :period)
        """)
    Page<Map<String, Object>> queryStatements(
            @Param("company") UUID companyId,
            @Param("type") String statementType,
            @Param("period") String cycle,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            Pageable pageable);

    @Query(value = """
        SELECT f.id as id, f.companyId as companyId, f.statementType as statementType,
            f.reportScope as reportScope, f.periodBasis as periodBasis, f.currency as currency,
            f.unitScale as unitScale, f.audited as audited, f.revisionNo as revision,
            f.isRestated as restated, p.fiscalYear as fiscalYear, p.periodType as periodType,
            p.startDate as periodStart, p.endDate as periodEnd, f.publishedAt as publishedAt,
            f.createdAt as storedAt, d.code as sourceCode, f.dataVersionId as versionId
        FROM FinancialStatementEntity f
        JOIN FinancialPeriodEntity p on p.id = f.financialPeriodId
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE f.companyId = :company
          AND f.isCurrent
          AND f.isCanonical
          AND f.id = :id
        """)
    Map<String, Object> findPublishedReport(
            @Param("company") UUID companyId,
            @Param("id") UUID id);

    @Query(value = """
        SELECT itemCode as code, itemName as name, parentItemCode as parentCode, value as value,
            unit as unit, displayOrder as displayOrder, isTotal as total
        FROM FinancialStatementItemEntity
        WHERE financialStatementId = :id
        ORDER BY displayOrder nulls last, itemCode, id limit 2001
        """)
    List<Map<String, Object>> findStatementItems(
            @Param("id") UUID statementId);

    @Query(value = """
        SELECT code as code, name as name, category as category, description as description,
            formula as formula, unit as unit, higherIsBetter as higherIsBetter
        FROM MetricDefinitionEntity
        ORDER BY category, code, id
        """, countQuery = """
        SELECT count(*)
        FROM MetricDefinitionEntity
        """)
    Page<Map<String, Object>> queryDefinitions(
            Pageable pageable);

    @Query(value = """
        SELECT m.id as id, d.code as code, d.name as name, d.category as category, d.unit as unit,
            m.asOfDate as asOfDate, m.value as value, m.valueText as valueText, m.isDerived as derived,
            m.calculationVersion as calculationVersion, m.qualityStatus as qualityStatus,
            s.code as sourceCode, p.periodType as periodType, p.endDate as periodEnd,
            m.dataVersionId as versionId, m.createdAt as storedAt
        FROM FinancialMetricEntity m
        JOIN MetricDefinitionEntity d on d.id = m.metricDefinitionId
        LEFT JOIN FinancialPeriodEntity p on p.id = m.financialPeriodId
        LEFT JOIN DataSourceEntity s on s.id = m.dataSourceId
        WHERE m.companyId = :company
          AND m.isCanonical
          AND (m.calculationVersion is null OR m.calculationVersion <> 'historical-actual-ratios-v1'
              OR exists(select 1 FROM FinancialStatementEntity sourceStatement
                  WHERE cast(sourceStatement.id as string) = cast(function('jsonb_extract_path_text', m.inputSnapshot, 'statementId') as string)
                    AND sourceStatement.companyId = m.companyId
                    AND sourceStatement.financialPeriodId = m.financialPeriodId
                    AND sourceStatement.isCurrent AND sourceStatement.isCanonical))
          AND m.qualityStatus in ('VALID', 'WARNING')
          AND ((m.dataVersionId is null
                  AND m.isDerived) or exists(select 1
                FROM DataVersionEntity v
                WHERE v.id = m.dataVersionId
                  AND v.status = 'ACTIVATED'))
          AND m.asOfDate >= :from
          AND m.asOfDate <= :to
          AND (:allCodes = true or d.code in (:codes))
          AND (:derived is null or m.isDerived = :derived)
          AND (:period is null or p.periodType = :period)
        ORDER BY m.asOfDate desc, d.code, m.id
        """, countQuery = """
        SELECT count(*)
        FROM FinancialMetricEntity m
        JOIN MetricDefinitionEntity d on d.id = m.metricDefinitionId
        LEFT JOIN FinancialPeriodEntity p on p.id = m.financialPeriodId
        LEFT JOIN DataSourceEntity s on s.id = m.dataSourceId
        WHERE m.companyId = :company
          AND m.isCanonical
          AND (m.calculationVersion is null OR m.calculationVersion <> 'historical-actual-ratios-v1'
              OR exists(select 1 FROM FinancialStatementEntity sourceStatement
                  WHERE cast(sourceStatement.id as string) = cast(function('jsonb_extract_path_text', m.inputSnapshot, 'statementId') as string)
                    AND sourceStatement.companyId = m.companyId
                    AND sourceStatement.financialPeriodId = m.financialPeriodId
                    AND sourceStatement.isCurrent AND sourceStatement.isCanonical))
          AND m.qualityStatus in ('VALID', 'WARNING')
          AND ((m.dataVersionId is null
                  AND m.isDerived) or exists(select 1
                FROM DataVersionEntity v
                WHERE v.id = m.dataVersionId
                  AND v.status = 'ACTIVATED'))
          AND m.asOfDate >= :from
          AND m.asOfDate <= :to
          AND (:allCodes = true or d.code in (:codes))
          AND (:derived is null or m.isDerived = :derived)
          AND (:period is null or p.periodType = :period)
        """)
    Page<Map<String, Object>> queryMetrics(
            @Param("company") UUID companyId,
            @Param("allCodes") boolean allCodes,
            @Param("codes") List<String> codes,
            @Param("derived") Boolean derived,
            @Param("period") String cycle,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            Pageable pageable);

    @Query(value = """
        SELECT t.code as code, t.name as name, t.unit as unit
        FROM (select distinct i.itemCode as code, i.itemName as name, i.unit as unit
            FROM FinancialStatementItemEntity i
            JOIN FinancialStatementEntity f on f.id = i.financialStatementId
            JOIN DataVersionEntity v on v.id = f.dataVersionId
              AND v.status = 'ACTIVATED'
            WHERE f.companyId = :company
              AND f.isCurrent
              AND f.isCanonical
              AND f.statementType = :type) t
        ORDER BY t.code, t.name, t.unit
        """, countQuery = """
        SELECT count(*)
        FROM (select distinct i.itemCode as code, i.itemName as name, i.unit as unit
            FROM FinancialStatementItemEntity i
            JOIN FinancialStatementEntity f on f.id = i.financialStatementId
            JOIN DataVersionEntity v on v.id = f.dataVersionId
              AND v.status = 'ACTIVATED'
            WHERE f.companyId = :company
              AND f.isCurrent
              AND f.isCanonical
              AND f.statementType = :type) t
        """)
    Page<Map<String, Object>> queryItems(
            @Param("company") UUID companyId,
            @Param("type") String statementType,
            Pageable pageable);

    @Query(value = """
        SELECT distinct p.id as id, p.fiscalYear as fiscalYear, p.periodType as periodType,
            p.startDate as periodStart, p.endDate as periodEnd
        FROM FinancialStatementEntity f
        JOIN FinancialPeriodEntity p on p.id = f.financialPeriodId
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE f.companyId = :company
          AND f.isCurrent
          AND f.isCanonical
          AND f.statementType = :type
          AND p.endDate between :from
          AND :to
          AND (p.periodType = :period or (:period = 'QUARTER'
                  AND p.periodType in ('Q1', 'Q2', 'Q3', 'Q4')))
          AND (:scope is null or f.reportScope = :scope)
        ORDER BY p.endDate desc, p.id desc limit :limit
        """)
    List<Map<String, Object>> findMatrixPeriods(
            @Param("company") UUID companyId,
            @Param("type") String type,
            @Param("period") String cycle,
            @Param("scope") String scope,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("limit") int limit);

    @Query(value = """
        SELECT p.id as periodId, i.itemCode as code, i.itemName as name, i.unit as unit,
            i.value as value, f.id as statementId, f.reportScope as scope, f.periodBasis as basis,
            f.currency as currency, f.unitScale as unitScale, d.code as sourceCode,
            f.publishedAt as publishedAt
        FROM FinancialStatementEntity f
        JOIN FinancialPeriodEntity p on p.id = f.financialPeriodId
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
          AND v.status = 'ACTIVATED'
        JOIN FinancialStatementItemEntity i on i.financialStatementId = f.id
        WHERE f.companyId = :company
          AND f.isCurrent
          AND f.isCanonical
          AND f.statementType = :type
          AND p.endDate between :from
          AND :to
          AND (p.periodType = :period or (:period = 'QUARTER'
                  AND p.periodType in ('Q1', 'Q2', 'Q3', 'Q4')))
          AND (:scope is null or f.reportScope = :scope)
          AND p.id in (:ids)
          AND i.itemCode in (:codes)
        ORDER BY p.endDate, p.id, i.itemCode, f.reportScope, f.id
        """)
    List<Map<String, Object>> findMatrixSeriesRows(
            @Param("company") UUID companyId,
            @Param("type") String type,
            @Param("period") String cycle,
            @Param("scope") String scope,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("ids") List<UUID> periodIds,
            @Param("codes") List<String> codes);

    @Query(value = """
        SELECT p.id as id, p.fiscalYear as fiscalYear, p.periodType as periodType,
            p.startDate as periodStart, p.endDate as periodEnd, count(*) as reportCount
        FROM FinancialStatementEntity f
        JOIN FinancialPeriodEntity p on p.id = f.financialPeriodId
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE f.companyId = :company
          AND f.isCurrent
          AND f.isCanonical
        GROUP BY p.id, p.fiscalYear, p.periodType, p.startDate, p.endDate
        ORDER BY p.endDate desc, p.periodType, p.id limit 501
        """)
    List<Map<String, Object>> findReportingPeriods(
            @Param("company") UUID companyId);

    @Query(value = """
        SELECT f.id as statementId, f.dataVersionId as versionId, v.status as versionStatus,
            v.activatedAt as activatedAt, d.code as sourceCode, d.name as sourceName,
            r.fetchedAt as sourceFetchedAt,
        case when lower(r.sourceUrl) like 'https://%' or lower(r.sourceUrl) like 'http://%' then r.sourceUrl end as sourceUrl,
            f.publishedAt as publishedAt, f.reportScope as reportScope, f.periodBasis as periodBasis,
            f.createdAt as storedAt
        FROM FinancialStatementEntity f
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
        LEFT JOIN RawPayloadEntity r on r.id = f.rawPayloadId
        WHERE f.id = :id
        """)
    Map<String, Object> findStatementLineage(
            @Param("id") UUID reportId);

    @Query(value = """
        SELECT m.id as id, m.companyId as companyId, m.securityId as observedSecurityId, d.code as code,
            d.name as name, d.category as category, d.description as description,
            d.formula as catalogFormula, d.unit as unit, d.higherIsBetter as higherIsBetter,
            m.value as value, m.valueText as valueText, m.asOfDate as asOfDate, m.isDerived as derived,
            m.calculationVersion as calculationVersion, m.qualityStatus as qualityStatus,
            m.createdAt as storedAt, p.fiscalYear as fiscalYear, p.periodType as periodType,
            p.startDate as periodStart, p.endDate as periodEnd, s.code as sourceCode, s.name as sourceName,
            m.dataVersionId as versionId, v.status as versionStatus, v.activatedAt as activatedAt,
            r.fetchedAt as sourceFetchedAt, r.sourceUrl as sourceUrl
        FROM FinancialMetricEntity m
        JOIN MetricDefinitionEntity d on d.id = m.metricDefinitionId
        LEFT JOIN FinancialPeriodEntity p on p.id = m.financialPeriodId
        LEFT JOIN DataSourceEntity s on s.id = m.dataSourceId
        LEFT JOIN DataVersionEntity v on v.id = m.dataVersionId
        LEFT JOIN RawPayloadEntity r on r.id = m.rawPayloadId
        WHERE m.id = :id
          AND m.companyId = :company
          AND m.isCanonical
          AND (m.calculationVersion is null OR m.calculationVersion <> 'historical-actual-ratios-v1'
              OR exists(select 1 FROM FinancialStatementEntity sourceStatement
                  WHERE cast(sourceStatement.id as string) = cast(function('jsonb_extract_path_text', m.inputSnapshot, 'statementId') as string)
                    AND sourceStatement.companyId = m.companyId
                    AND sourceStatement.financialPeriodId = m.financialPeriodId
                    AND sourceStatement.isCurrent AND sourceStatement.isCanonical))
          AND m.qualityStatus in ('VALID', 'WARNING')
          AND ((m.dataVersionId is null
                  AND m.isDerived) or v.status = 'ACTIVATED')
        """)
    Map<String, Object> findMetricLineage(
            @Param("id") UUID metricId,
            @Param("company") UUID companyId);

    @Query(value = """
        SELECT count(*)>0
        FROM MetricDefinitionEntity
        WHERE code = :metric
        """)
    boolean existsMetricCode(
            @Param("metric") String code);

    @Query(value = """
        SELECT s.id as id, s.symbol as symbol, s.exchange as exchange, s.securityType as securityType,
            s.currency as currency, s.isActive as active, s.isPrimary as primary, s.listedDate as listedDate,
            s.delistedDate as delistedDate, s.sharesOutstanding as sharesOutstanding, s.parValue as parValue,
            s.companyId as companyId, c.legalName as companyName, c.shortName as shortName,
            c.industryName as industryName, c.sectorName as sectorName , d.code as metricCode,
            d.name as metricName, d.unit as unit, metric.value as value, metric.valueText as valueText,
            :derived as derived, metric.calculationVersion as calculationVersion,
            metric.asOfDate as asOfDate, metric.source as sourceCode, metric.quality as qualityStatus,
            coalesce(metric.candidates, 0) as candidateCount,
        case when metric.candidates > 1 then 'AMBIGUOUS' when metric.candidates is null then 'MISSING' else 'AVAILABLE' end as metricState
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        LEFT JOIN MetricDefinitionEntity d on d.code = :metric
        LEFT JOIN lateral ( select m.asOfDate as asOfDate, count(*) as candidates,
            case when count(*) = 1 then min(m.value) end as value,
            case when count(*) = 1 then min(m.valueText) end as valueText,
            case when count(*) = 1 then min(m.qualityStatus) end as quality,
            case when count(*) = 1 then min(m.calculationVersion) end as calculationVersion,
            case when count(*) = 1 then min(ds.code) end as source
            FROM FinancialMetricEntity m
            LEFT JOIN DataSourceEntity ds on ds.id = m.dataSourceId
            WHERE m.companyId = s.companyId
              AND (m.securityId is null or m.securityId = s.id)
              AND m.metricDefinitionId = d.id
              AND m.isCanonical
          AND (m.calculationVersion is null OR m.calculationVersion <> 'historical-actual-ratios-v1'
              OR exists(select 1 FROM FinancialStatementEntity sourceStatement
                  WHERE cast(sourceStatement.id as string) = cast(function('jsonb_extract_path_text', m.inputSnapshot, 'statementId') as string)
                    AND sourceStatement.companyId = m.companyId
                    AND sourceStatement.financialPeriodId = m.financialPeriodId
                    AND sourceStatement.isCurrent AND sourceStatement.isCanonical))
              AND m.qualityStatus in ('VALID', 'WARNING')
              AND m.isDerived = :derived
              AND m.asOfDate <= :asOf
              AND ((m.dataVersionId is null
                      AND m.isDerived) or exists(select 1
                    FROM DataVersionEntity v
                    WHERE v.id = m.dataVersionId
                      AND v.status = 'ACTIVATED'))
            GROUP BY m.asOfDate
            ORDER BY m.asOfDate desc limit 1 ) metric on 1 = 1
        WHERE s.isActive
          AND c.isActive
          AND (s.symbol ilike :search or c.legalName ilike :search or c.shortName ilike :search)
          AND (:exchange is null or s.exchange = :exchange)
          AND (:industry is null or c.industryName = :industry)
          AND (:min is null or metric.value >= :min)
          AND (:max is null or metric.value <= :max)
        ORDER BY case when :ordering = 'METRIC_ASC' then metric.value end asc nulls last,
        case when :ordering = 'METRIC_DESC' then metric.value end desc nulls last, s.symbol, s.exchange,
            s.id
        """, countQuery = """
        SELECT count(*)
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        LEFT JOIN MetricDefinitionEntity d on d.code = :metric
        LEFT JOIN lateral ( select m.asOfDate as asOfDate, count(*) as candidates,
            case when count(*) = 1 then min(m.value) end as value,
            case when count(*) = 1 then min(m.valueText) end as valueText,
            case when count(*) = 1 then min(m.qualityStatus) end as quality,
            case when count(*) = 1 then min(m.calculationVersion) end as calculationVersion,
            case when count(*) = 1 then min(ds.code) end as source
            FROM FinancialMetricEntity m
            LEFT JOIN DataSourceEntity ds on ds.id = m.dataSourceId
            WHERE m.companyId = s.companyId
              AND (m.securityId is null or m.securityId = s.id)
              AND m.metricDefinitionId = d.id
              AND m.isCanonical
          AND (m.calculationVersion is null OR m.calculationVersion <> 'historical-actual-ratios-v1'
              OR exists(select 1 FROM FinancialStatementEntity sourceStatement
                  WHERE cast(sourceStatement.id as string) = cast(function('jsonb_extract_path_text', m.inputSnapshot, 'statementId') as string)
                    AND sourceStatement.companyId = m.companyId
                    AND sourceStatement.financialPeriodId = m.financialPeriodId
                    AND sourceStatement.isCurrent AND sourceStatement.isCanonical))
              AND m.qualityStatus in ('VALID', 'WARNING')
              AND m.isDerived = :derived
              AND m.asOfDate <= :asOf
              AND ((m.dataVersionId is null
                      AND m.isDerived) or exists(select 1
                    FROM DataVersionEntity v
                    WHERE v.id = m.dataVersionId
                      AND v.status = 'ACTIVATED'))
            GROUP BY m.asOfDate
            ORDER BY m.asOfDate desc limit 1 ) metric on 1 = 1
        WHERE s.isActive
          AND c.isActive
          AND (s.symbol ilike :search or c.legalName ilike :search or c.shortName ilike :search)
          AND (:exchange is null or s.exchange = :exchange)
          AND (:industry is null or c.industryName = :industry)
          AND (:min is null or metric.value >= :min)
          AND (:max is null or metric.value <= :max)
        """)
    Page<Map<String, Object>> screenMetrics(
            @Param("search") String search,
            @Param("exchange") String exchange,
            @Param("industry") String industry,
            @Param("metric") String metric,
            @Param("derived") boolean derived,
            @Param("asOf") LocalDate asOf,
            @Param("min") BigDecimal min,
            @Param("max") BigDecimal max,
            @Param("ordering") String ordering,
            Pageable pageable);

    @Query(value = """
        SELECT code as code, name as name, category as category, unit as unit
        FROM MetricDefinitionEntity
        WHERE code in (:codes)
        ORDER BY code
        """)
    List<Map<String, Object>> findMetricDefinitionsByCodes(
            @Param("codes") List<String> codes);

    @Query(value = """
        SELECT s.id as securityId, d.code as metricCode, d.name as metricName, d.unit as unit,
            metric.value as value, metric.valueText as valueText, :derived as derived,
            metric.calculationVersion as calculationVersion, metric.asOfDate as asOfDate,
            metric.source as sourceCode, metric.quality as qualityStatus, coalesce(metric.candidates,
            0) as candidateCount,
        case when metric.candidates > 1 then 'AMBIGUOUS' when metric.candidates is null then 'MISSING' else 'AVAILABLE' end as metricState
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        JOIN MetricDefinitionEntity d on d.code in (:codes)
        LEFT JOIN lateral ( select m.asOfDate as asOfDate, count(*) as candidates,
            case when count(*) = 1 then min(m.value) end as value,
            case when count(*) = 1 then min(m.valueText) end as valueText,
            case when count(*) = 1 then min(m.qualityStatus) end as quality,
            case when count(*) = 1 then min(m.calculationVersion) end as calculationVersion,
            case when count(*) = 1 then min(ds.code) end as source
            FROM FinancialMetricEntity m
            LEFT JOIN DataSourceEntity ds on ds.id = m.dataSourceId
            WHERE m.companyId = s.companyId
              AND (m.securityId is null or m.securityId = s.id)
              AND m.metricDefinitionId = d.id
              AND m.isCanonical
          AND (m.calculationVersion is null OR m.calculationVersion <> 'historical-actual-ratios-v1'
              OR exists(select 1 FROM FinancialStatementEntity sourceStatement
                  WHERE cast(sourceStatement.id as string) = cast(function('jsonb_extract_path_text', m.inputSnapshot, 'statementId') as string)
                    AND sourceStatement.companyId = m.companyId
                    AND sourceStatement.financialPeriodId = m.financialPeriodId
                    AND sourceStatement.isCurrent AND sourceStatement.isCanonical))
              AND m.qualityStatus in ('VALID', 'WARNING')
              AND m.isDerived = :derived
              AND m.asOfDate <= :asOf
              AND ((m.dataVersionId is null
                      AND m.isDerived) or exists(select 1
                    FROM DataVersionEntity v
                    WHERE v.id = m.dataVersionId
                      AND v.status = 'ACTIVATED'))
            GROUP BY m.asOfDate
            ORDER BY m.asOfDate desc limit 1 ) metric on 1 = 1
        WHERE s.id in (:ids)
        ORDER BY s.symbol, s.exchange, d.code
        """)
    List<Map<String, Object>> findSecurityMetricRows(
            @Param("ids") List<UUID> securityIds,
            @Param("codes") List<String> codes,
            @Param("derived") boolean derived,
            @Param("asOf") LocalDate asOf);
}
