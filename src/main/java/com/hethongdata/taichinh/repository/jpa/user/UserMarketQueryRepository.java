package com.hethongdata.taichinh.repository.jpa.user;

import com.hethongdata.taichinh.entity.MarketPriceEntity;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserMarketQueryRepository extends JpaRepository<MarketPriceEntity, Long> {

    @Query(value = """
        SELECT p.id as id, p.priceTimestamp as timestamp, cast(function('timezone', 'Asia/Ho_Chi_Minh',
            p.priceTimestamp) as LocalDate) as tradingDate, p.intervalCode as interval, p.openPrice as open,
            p.highPrice as high, p.lowPrice as low, p.closePrice as close, p.volume as volume,
            p.tradingValue as tradingValue, p.priceBasis as priceBasis, p.updatedAt as storedAt,
            d.code as sourceCode, d.name as sourceName, p.dataVersionId as versionId,
            security.currency as currency, 'SHARES' as volumeUnit
        FROM MarketPriceEntity p
        JOIN SecurityEntity security on security.id = p.securityId
        JOIN DataSourceEntity d on d.id = p.dataSourceId
        JOIN DataVersionEntity v on v.id = p.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE p.securityId = :id
          AND p.isCanonical
          AND p.intervalCode = :interval
          AND p.priceTimestamp >= :start
          AND p.priceTimestamp < :until
        ORDER BY p.priceTimestamp, p.id
        """)
    Slice<Map<String, Object>> queryPrices(
            @Param("id") UUID securityId,
            @Param("interval") String interval,
            @Param("start") Instant start,
            @Param("until") Instant until,
            Pageable pageable);

    @Query(value = """
        SELECT count(*)
        FROM MarketPriceEntity p
        JOIN SecurityEntity security on security.id = p.securityId
        JOIN DataSourceEntity d on d.id = p.dataSourceId
        JOIN DataVersionEntity v on v.id = p.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE p.securityId = :id
          AND p.isCanonical
          AND p.intervalCode = :interval
          AND p.priceTimestamp >= :start
          AND p.priceTimestamp < :until
        """)
    long countPrices(
            @Param("id") UUID securityId,
            @Param("interval") String interval,
            @Param("start") Instant start,
            @Param("until") Instant until);

    @Query(value = """
        SELECT p.id as id, p.priceTimestamp as timestamp, cast(function('timezone', 'Asia/Ho_Chi_Minh',
            p.priceTimestamp) as LocalDate) as tradingDate, p.intervalCode as interval, p.openPrice as open,
            p.highPrice as high, p.lowPrice as low, p.closePrice as close, p.volume as volume,
            p.tradingValue as tradingValue, p.priceBasis as priceBasis, p.updatedAt as storedAt,
            d.code as sourceCode, d.name as sourceName, p.dataVersionId as versionId,
            security.currency as currency, 'SHARES' as volumeUnit
        FROM MarketPriceEntity p
        JOIN SecurityEntity security on security.id = p.securityId
        JOIN DataSourceEntity d on d.id = p.dataSourceId
        JOIN DataVersionEntity v on v.id = p.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE p.securityId = :id
          AND p.isCanonical
          AND p.intervalCode = :interval
        ORDER BY p.priceTimestamp desc, p.id desc limit 1
        """)
    List<Map<String, Object>> findLatestPrice(
            @Param("id") UUID securityId,
            @Param("interval") String interval);

    @Query(value = """
        SELECT s.symbol as symbol, s.exchange as exchange, s.currency as currency,
            'SHARES' as volumeUnit, c.legalName as companyName, p.closePrice as close,
            cast(function('timezone', 'Asia/Ho_Chi_Minh', p.priceTimestamp) as LocalDate) as tradingDate,
            p.priceTimestamp as timestamp, p.volume as volume, d.code as sourceCode,
            p.priceBasis as priceBasis, previous.closePrice as previousClose,
        case when previous.closePrice > 0
          AND previous.dataSourceId = p.dataSourceId
          AND previous.priceBasis = p.priceBasis
          AND p.priceBasis<>'UNKNOWN' then round((p.closePrice/previous.closePrice-1)*100,
            8) end as changePercent
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        LEFT JOIN MarketPriceEntity p on p.id = ( select m.id
            FROM MarketPriceEntity m
            JOIN DataVersionEntity v on v.id = m.dataVersionId
              AND v.status = 'ACTIVATED'
            WHERE m.securityId = s.id
              AND m.isCanonical
              AND m.intervalCode = '1d'
              AND m.priceTimestamp < :until
            ORDER BY m.priceTimestamp desc, m.id desc limit 1)
        LEFT JOIN DataSourceEntity d on d.id = p.dataSourceId
        LEFT JOIN MarketPriceEntity previous on previous.id = ( select m.id
            FROM MarketPriceEntity m
            JOIN DataVersionEntity v on v.id = m.dataVersionId
              AND v.status = 'ACTIVATED'
            WHERE m.securityId = s.id
              AND m.isCanonical
              AND m.intervalCode = '1d'
              AND m.priceTimestamp<p.priceTimestamp
            ORDER BY m.priceTimestamp desc, m.id desc limit 1)
        WHERE s.isActive
          AND c.isActive
          AND (:exchange is null or s.exchange = :exchange)
        ORDER BY s.symbol, s.exchange, s.id limit 501
        """)
    List<Map<String, Object>> findOverviewQuotes(
            @Param("exchange") String exchange,
            @Param("until") Instant until);

    @Query(value = """
        SELECT i.code as code, i.name as name, i.exchange as exchange, i.currency as currency,
            'POINTS' as unit, price.closeValue as close, price.priceTimestamp as timestamp,
            cast(function('timezone', 'Asia/Ho_Chi_Minh', price.priceTimestamp) as LocalDate) as tradingDate,
            d.code as sourceCode
        FROM MarketIndexEntity i
        LEFT JOIN IndexPriceEntity price on price.id = ( select p.id
            FROM IndexPriceEntity p
            JOIN DataVersionEntity v on v.id = p.dataVersionId
              AND v.status = 'ACTIVATED'
            WHERE p.marketIndexId = i.id
              AND p.isCanonical
              AND p.intervalCode = '1d'
              AND p.priceTimestamp < :until
            ORDER BY p.priceTimestamp desc, p.id desc limit 1)
        LEFT JOIN DataSourceEntity d on d.id = price.dataSourceId
        WHERE i.isActive
        ORDER BY i.code, i.id limit 101
        """)
    List<Map<String, Object>> findOverviewIndices(
            @Param("until") Instant until);

    @Query(value = """
        SELECT s.exchange as exchange, count(*) as count
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        WHERE s.isActive
          AND c.isActive
        GROUP BY s.exchange
        ORDER BY s.exchange
        """)
    List<Map<String, Object>> findFilterExchanges();

    @Query(value = """
        SELECT c.industryName as name, count(distinct c.id) as count
        FROM SecurityEntity s
        JOIN CompanyEntity c on c.id = s.companyId
        WHERE s.isActive
          AND c.isActive
          AND c.industryName is not null
        GROUP BY c.industryName
        ORDER BY c.industryName
        """)
    List<Map<String, Object>> findFilterIndustries();

    @Query(value = """
        SELECT id as id, code as code, name as name, exchange as exchange, currency as currency,
            isActive as active
        FROM MarketIndexEntity
        WHERE code = :code
        """)
    Map<String, Object> findIndex(
            @Param("code") String code);

    @Query(value = """
        SELECT i.id as id, i.code as code, i.name as name, i.exchange as exchange,
            i.currency as currency, i.isBenchmark as benchmark, i.isActive as active
        FROM MarketIndexEntity i
        WHERE i.isActive
        ORDER BY i.code, i.id
        """, countQuery = """
        SELECT count(*)
        FROM MarketIndexEntity i
        WHERE i.isActive
        """)
    Page<Map<String, Object>> queryIndices(
            Pageable pageable);

    @Query(value = """
        SELECT p.id as id, p.priceTimestamp as timestamp, cast(function('timezone', 'Asia/Ho_Chi_Minh',
            p.priceTimestamp) as LocalDate) as tradingDate, p.openValue as open, p.highValue as high,
            p.lowValue as low, p.closeValue as close, p.volume as volume, p.tradingValue as tradingValue,
            p.intervalCode as interval, 'POINTS' as unit, d.code as sourceCode, p.dataVersionId as versionId
        FROM IndexPriceEntity p
        JOIN DataSourceEntity d on d.id = p.dataSourceId
        JOIN DataVersionEntity v on v.id = p.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE p.marketIndexId = :id
          AND p.isCanonical
          AND p.intervalCode = '1d'
          AND p.priceTimestamp >= :start
          AND p.priceTimestamp < :until
        ORDER BY p.priceTimestamp, p.id
        """)
    Slice<Map<String, Object>> queryIndexPrices(
            @Param("id") UUID indexId,
            @Param("start") Instant start,
            @Param("until") Instant until,
            Pageable pageable);

    @Query(value = """
        SELECT count(*)
        FROM IndexPriceEntity p
        JOIN DataSourceEntity d on d.id = p.dataSourceId
        JOIN DataVersionEntity v on v.id = p.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE p.marketIndexId = :id
          AND p.isCanonical
          AND p.intervalCode = '1d'
          AND p.priceTimestamp >= :start
          AND p.priceTimestamp < :until
        """)
    long countIndexPrices(
            @Param("id") UUID indexId,
            @Param("start") Instant start,
            @Param("until") Instant until);

    @Query(value = """
        SELECT s.symbol as symbol, s.exchange as exchange, c.legalName as companyName,
            m.effectiveFrom as effectiveFrom, m.effectiveTo as effectiveTo, m.weight as weight
        FROM SecurityIndexMembershipEntity m
        JOIN SecurityEntity s on s.id = m.securityId
        JOIN CompanyEntity c on c.id = s.companyId
        WHERE m.marketIndexId = :id
          AND m.effectiveFrom <= :date
          AND (m.effectiveTo is null or m.effectiveTo > :date)
        ORDER BY s.symbol, s.exchange, m.id
        """, countQuery = """
        SELECT count(*)
        FROM SecurityIndexMembershipEntity m
        JOIN SecurityEntity s on s.id = m.securityId
        JOIN CompanyEntity c on c.id = s.companyId
        WHERE m.marketIndexId = :id
          AND m.effectiveFrom <= :date
          AND (m.effectiveTo is null or m.effectiveTo > :date)
        """)
    Page<Map<String, Object>> queryMembers(
            @Param("id") UUID indexId,
            @Param("date") LocalDate date,
            Pageable pageable);

    @Query(value = """
        SELECT m.id as id, m.code as code, m.name as name, m.countryCode as countryCode,
            m.frequency as frequency, m.unit as unit, m.description as description, d.code as sourceCode
        FROM MacroSeriesEntity m
        JOIN DataSourceEntity d on d.id = m.dataSourceId
        WHERE m.isActive
        ORDER BY m.code, d.code, m.id
        """, countQuery = """
        SELECT count(*)
        FROM MacroSeriesEntity m
        JOIN DataSourceEntity d on d.id = m.dataSourceId
        WHERE m.isActive
        """)
    Page<Map<String, Object>> queryMacroSeries(
            Pageable pageable);

    @Query(value = """
        SELECT point.seriesId as seriesId, point.day as date, point.amount as value
        FROM (
            SELECT o.macroSeriesId as seriesId, o.observationDate as day, o.value as amount,
                   row_number() over (partition by o.macroSeriesId order by o.observationDate desc, o.id desc) as positionNumber
            FROM MacroObservationEntity o
            JOIN DataVersionEntity v on v.id = o.dataVersionId and v.status = 'ACTIVATED'
            WHERE o.macroSeriesId in (:ids) and o.value is not null
              AND o.observationDate between :start and :end
        ) point
        WHERE point.positionNumber <= :points
        ORDER BY point.seriesId, point.positionNumber desc
        """)
    List<Map<String, Object>> findMacroTrends(
            @Param("ids") List<UUID> ids,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end,
            @Param("points") int points);

    @Query(value = """
        SELECT count(*)>0
        FROM MacroSeriesEntity
        WHERE id = :id
          AND isActive
        """)
    boolean existsMacroSeries(
            @Param("id") UUID id);

    @Query(value = """
        SELECT o.id as id, m.code as code, m.unit as unit, m.frequency as frequency,
            m.countryCode as countryCode, o.observationDate as date, o.value as value,
            o.valueText as valueText, o.updatedAt as storedAt, d.code as sourceCode,
            o.dataVersionId as versionId
        FROM MacroObservationEntity o
        JOIN MacroSeriesEntity m on m.id = o.macroSeriesId
        JOIN DataSourceEntity d on d.id = m.dataSourceId
        JOIN DataVersionEntity v on v.id = o.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE o.macroSeriesId = :id
          AND o.observationDate >= :start
          AND o.observationDate <= :end
        ORDER BY o.observationDate, o.id
        """, countQuery = """
        SELECT count(*)
        FROM MacroObservationEntity o
        JOIN MacroSeriesEntity m on m.id = o.macroSeriesId
        JOIN DataSourceEntity d on d.id = m.dataSourceId
        JOIN DataVersionEntity v on v.id = o.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE o.macroSeriesId = :id
          AND o.observationDate >= :start
          AND o.observationDate <= :end
        """)
    Page<Map<String, Object>> queryMacroObservations(
            @Param("id") UUID id,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end,
            Pageable pageable);

    @Query(value = """
        SELECT f.id as id, f.tradingDate as tradingDate, f.buyVolume as buyVolume,
            f.sellVolume as sellVolume, 'SHARES' as volumeUnit,
            case when d.code = 'CAFEF' then cast(cast(function('jsonb_extract_path_text', f.sourceRecord, 'GtMua') as string) as BigDecimal) end as buyValue,
            case when d.code = 'CAFEF' then cast(cast(function('jsonb_extract_path_text', f.sourceRecord, 'GtBan') as string) as BigDecimal) end as sellValue,
            'VND' as valueUnit, f.sourceObservedAt as sourceObservedAt,
            f.createdAt as storedAt, d.code as sourceCode, f.dataVersionId as versionId
        FROM SecurityForeignObservationEntity f
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE f.securityId = :security
          AND f.isCanonical
          AND f.tradingDate between :from
          AND :to
        ORDER BY f.tradingDate, f.id
        """, countQuery = """
        SELECT count(*)
        FROM SecurityForeignObservationEntity f
        JOIN DataSourceEntity d on d.id = f.dataSourceId
        JOIN DataVersionEntity v on v.id = f.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE f.securityId = :security
          AND f.isCanonical
          AND f.tradingDate between :from
          AND :to
        """)
    Page<Map<String, Object>> queryForeign(
            @Param("security") UUID securityId,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            Pageable pageable);

    @Query(value = """
        SELECT r.id as id, r.observedAt as observedAt, r.sourceEffectiveAt as sourceEffectiveAt,
            r.industryName as industryName, r.outstandingShares as outstandingShares,
            r.currentVenueListingDate as currentVenueListingDate, r.delistedDate as delistedDate,
            r.listingStatus as listingStatus, d.code as sourceCode, r.dataVersionId as versionId
        FROM SecurityReferenceObservationEntity r
        JOIN DataSourceEntity d on d.id = r.dataSourceId
        JOIN DataVersionEntity v on v.id = r.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE r.securityId = :security
          AND r.observedAt >= :start
          AND r.observedAt < :until
        ORDER BY r.observedAt desc, r.id
        """, countQuery = """
        SELECT count(*)
        FROM SecurityReferenceObservationEntity r
        JOIN DataSourceEntity d on d.id = r.dataSourceId
        JOIN DataVersionEntity v on v.id = r.dataVersionId
          AND v.status = 'ACTIVATED'
        WHERE r.securityId = :security
          AND r.observedAt >= :start
          AND r.observedAt < :until
        """)
    Page<Map<String, Object>> queryReference(
            @Param("security") UUID securityId,
            @Param("start") Instant start,
            @Param("until") Instant until,
            Pageable pageable);

    @Query(value = """
        SELECT p.id as id, p.priceTimestamp as timestamp, cast(function('timezone', 'Asia/Ho_Chi_Minh',
            p.priceTimestamp) as LocalDate) as tradingDate, p.intervalCode as interval, p.openPrice as open,
            p.highPrice as high, p.lowPrice as low, p.closePrice as close, p.volume as volume,
            p.tradingValue as tradingValue, p.priceBasis as priceBasis, p.updatedAt as storedAt,
            d.code as sourceCode, d.name as sourceName, p.dataVersionId as versionId,
            security.currency as currency, 'SHARES' as volumeUnit , v.status as versionStatus,
            v.activatedAt as activatedAt, r.fetchedAt as sourceFetchedAt, r.sourceUrl as sourceUrl
        FROM MarketPriceEntity p
        JOIN SecurityEntity security on security.id = p.securityId
        JOIN DataSourceEntity d on d.id = p.dataSourceId
        JOIN DataVersionEntity v on v.id = p.dataVersionId
          AND v.status = 'ACTIVATED'
        LEFT JOIN RawPayloadEntity r on r.id = p.rawPayloadId
        WHERE p.id = :id
          AND p.securityId = :security
          AND p.isCanonical
          AND p.intervalCode in ('1d', 'snapshot')
        """)
    Map<String, Object> findPriceLineage(
            @Param("id") long id,
            @Param("security") UUID securityId);
}
