package com.hethongdata.taichinh.repository.jpa.user;

import com.hethongdata.taichinh.entity.master.SecurityEntity;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserSecurityQueryRepository extends JpaRepository<SecurityEntity, UUID> {

    @Query(value = """
        SELECT s.id as id, s.symbol as symbol, s.exchange as exchange, s.securityType as securityType,
            s.currency as currency, s.isActive as active, s.isPrimary as primary, s.listedDate as listedDate,
            s.delistedDate as delistedDate, s.sharesOutstanding as sharesOutstanding, s.parValue as parValue,
            s.companyId as companyId, c.legalName as companyName, c.shortName as shortName,
            c.industryName as industryName, c.sectorName as sectorName
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        WHERE (:activeOnly = false or (s.isActive
                  AND c.isActive))
          AND (s.symbol ilike :search or c.legalName ilike :search or c.shortName ilike :search)
          AND (:exchange is null or s.exchange = :exchange)
        ORDER BY s.symbol, s.exchange, s.id
        """, countQuery = """
        SELECT count(*)
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        WHERE (:activeOnly = false or (s.isActive
                  AND c.isActive))
          AND (s.symbol ilike :search or c.legalName ilike :search or c.shortName ilike :search)
          AND (:exchange is null or s.exchange = :exchange)
        """)
    Page<Map<String, Object>> querySecurities(
            @Param("search") String search,
            @Param("exchange") String exchange,
            @Param("activeOnly") boolean activeOnly,
            Pageable pageable);

    @Query(value = """
        SELECT id as id, companyCode as companyCode, legalName as legalName, shortName as shortName,
            englishName as englishName, industryCode as industryCode, industryName as industryName,
            sectorName as sectorName, website as website, headquarters as headquarters,
            foundedDate as foundedDate, listingStatus as listingStatus, description as description,
            isActive as active, updatedAt as updatedAt
        FROM CompanyEntity
        WHERE id = :id
        """)
    Map<String, Object> findCompanyRow(
            @Param("id") UUID id);

    @Query(value = """
        SELECT s.id as id, s.symbol as symbol, s.exchange as exchange, s.securityType as securityType,
            s.currency as currency, s.isActive as active, s.isPrimary as primary, s.listedDate as listedDate,
            s.delistedDate as delistedDate, s.sharesOutstanding as sharesOutstanding, s.parValue as parValue,
            s.companyId as companyId, c.legalName as companyName, c.shortName as shortName,
            c.industryName as industryName, c.sectorName as sectorName
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        WHERE c.id = :id
        ORDER BY s.symbol, s.exchange, s.id
        """)
    List<Map<String, Object>> findCompanySecurities(
            @Param("id") UUID companyId);

    @Query(value = """
        SELECT c.id as id, c.companyCode as companyCode, c.legalName as legalName,
            c.shortName as shortName, c.industryName as industryName, c.sectorName as sectorName,
            c.isActive as active
        FROM CompanyEntity c
        WHERE (:activeOnly = false or c.isActive)
          AND (c.legalName ilike :search or c.shortName ilike :search or c.companyCode ilike :search)
        ORDER BY c.legalName, c.id
        """, countQuery = """
        SELECT count(*)
        FROM CompanyEntity c
        WHERE (:activeOnly = false or c.isActive)
          AND (c.legalName ilike :search or c.shortName ilike :search or c.companyCode ilike :search)
        """)
    Page<Map<String, Object>> queryCompanies(
            @Param("search") String search,
            @Param("activeOnly") boolean activeOnly,
            Pageable pageable);

    @Query(value = """
        SELECT count(*) as count, min(p.priceTimestamp) as firstTimestamp,
            max(p.priceTimestamp) as lastTimestamp, max(p.updatedAt) as lastStoredAt
        FROM MarketPriceEntity p
        JOIN DataVersionEntity v on v.id = p.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE p.securityId = :security
          AND p.isCanonical
          AND p.intervalCode = '1d'
        """)
    Map<String, Object> findPriceCoverage(
            @Param("security") UUID securityId);

    @Query(value = """
        SELECT count(*) as count, min(p.endDate) as firstPeriodEnd, max(p.endDate) as lastPeriodEnd,
            count(*) filter(where f.publishedAt is null) as missingPublishedAt,
            count(*) filter(where f.reportScope is null or f.reportScope = 'UNKNOWN') as unknownScope,
            count(*) filter(where f.periodBasis is null or f.periodBasis = 'UNKNOWN') as unknownPeriodBasis,
            max(f.createdAt) as lastStoredAt
        FROM FinancialStatementEntity f
        JOIN FinancialPeriodEntity p on p.id = f.financialPeriodId
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE f.companyId = :company
          AND f.isCurrent
          AND f.isCanonical
        """)
    Map<String, Object> findReportCoverage(
            @Param("company") UUID companyId);

    @Query(value = """
        SELECT count(*) as count, min(m.asOfDate) as firstAsOfDate, max(m.asOfDate) as lastAsOfDate,
            max(m.createdAt) as lastStoredAt
        FROM FinancialMetricEntity m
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
        """)
    Map<String, Object> findMetricCoverage(
            @Param("company") UUID companyId);

    @Query(value = """
        SELECT count(*) as count, max(n.publishedAt) as lastPublishedAt,
            max(n.crawledAt) as lastCrawledAt
        FROM NewsArticleEntity n
        JOIN DataSourceEntity d on d.id = n.dataSourceId
        WHERE n.duplicateOfNewsArticleId is null
          AND n.dedupStatus = 'UNIQUE'
          AND not n.isDeletedSource
          AND coalesce(function('jsonb_extract_path_text', n.metadata, 'is_test'), 'false')<>'true'
          AND exists(select 1
            FROM RawPayloadEntity r
            JOIN DataVersionEntity v on v.ingestionRunId = r.ingestionRun.id
              AND v.status = 'ACTIVATED'
            WHERE r.id = n.rawPayloadId)
          AND exists(select 1
            FROM NewsArticleCompanyEntity x
            WHERE x.newsArticleId = n.id
              AND (x.securityId = :security or (x.securityId is null
                      AND x.companyId = :company)))
        """)
    Map<String, Object> findNewsCoverage(
            @Param("security") UUID securityId,
            @Param("company") UUID companyId);

    @Query(value = """
        SELECT s.id as id, s.symbol as symbol, s.exchange as exchange, s.securityType as securityType,
            s.currency as currency, s.isActive as active, s.isPrimary as primary, s.listedDate as listedDate,
            s.delistedDate as delistedDate, s.sharesOutstanding as sharesOutstanding, s.parValue as parValue,
            s.companyId as companyId, c.legalName as companyName, c.shortName as shortName,
            c.industryName as industryName, c.sectorName as sectorName
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        WHERE s.symbol = :symbol
          AND (:exchange is null or s.exchange = :exchange)
        """)
    List<Map<String, Object>> resolve(
            @Param("symbol") String symbol,
            @Param("exchange") String exchange);
}
