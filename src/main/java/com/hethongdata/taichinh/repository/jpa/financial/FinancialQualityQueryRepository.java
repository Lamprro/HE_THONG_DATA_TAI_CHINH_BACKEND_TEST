package com.hethongdata.taichinh.repository.jpa.financial;

import com.hethongdata.taichinh.entity.FinancialStatementEntity;
import java.sql.Date;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface FinancialQualityQueryRepository extends JpaRepository<FinancialStatementEntity, UUID> {
    @Query(value = """
        SELECT count(*) AS canonical_statements,
         count(*) FILTER(WHERE s.published_at IS NULL) AS missing_publication,
         count(*) FILTER(WHERE s.report_scope IS NULL OR s.report_scope='UNKNOWN') AS missing_scope,
         count(*) FILTER(WHERE COALESCE(s.metadata_provenance#>>'{source,revision_status}','UNKNOWN')='UNKNOWN') AS missing_revision,
         count(*) FILTER(WHERE s.unit_scale IS NULL OR s.currency IS NULL) AS missing_unit
        FROM financial_statements s JOIN securities se ON se.id=s.security_id
        WHERE se.symbol=:symbol AND s.is_current AND s.is_canonical
        """, nativeQuery = true)
    Map<String, Object> findStatementStatusCounts(String symbol);

    @Query(value = """
        SELECT se.symbol,count(s.id) AS canonical_statements,
         count(s.id) FILTER(WHERE s.published_at IS NULL) AS missing_publication,
         count(s.id) FILTER(WHERE s.report_scope IS NULL OR s.report_scope='UNKNOWN') AS missing_scope
        FROM securities se JOIN financial_statements s ON s.security_id=se.id AND s.is_current AND s.is_canonical
        GROUP BY se.id,se.symbol ORDER BY se.symbol
        """, nativeQuery = true)
    List<Map<String, Object>> findCoverage();

    default List<UUID> findSecurityIds(String symbol, String exchange) {
        return findSecurityIdsOnExchange(symbol, exchange == null || exchange.isBlank() ? "" : exchange.trim());
    }

    @Query(value = """
            SELECT id FROM securities WHERE upper(symbol)=upper(:symbol)
            AND (:exchange='' OR upper(exchange)=upper(:exchange))
            ORDER BY CASE WHEN is_active THEN 0 ELSE 1 END, id
            """, nativeQuery = true)
    List<UUID> findSecurityIdsOnExchange(String symbol, String exchange);

    default List<LocalDate> findVNIndexCalendar(LocalDate start, LocalDate end) {
        return findIndexDates(start, end).stream().map(Date::toLocalDate).toList();
    }

    default List<LocalDate> findFallbackCalendar(LocalDate start, LocalDate end) {
        return findDailyPriceCalendar(start, end).stream().map(Date::toLocalDate).toList();
    }

    default Set<LocalDate> findExistingPriceDates(UUID securityId, LocalDate start, LocalDate end) {
        return new HashSet<>(findPriceDates(securityId, start, end).stream().map(Date::toLocalDate).toList());
    }

    @Query(value = """
        SELECT DISTINCT (p.price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS d
        FROM index_prices p
        JOIN market_indices i ON i.id = p.market_index_id
        WHERE i.code = 'VNINDEX' AND p.interval_code = '1d' AND p.is_canonical
          AND (p.price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')::date BETWEEN :start AND :end
        ORDER BY d
        """, nativeQuery = true)
    List<Date> findIndexDates(LocalDate start, LocalDate end);

    @Query(value = """
        SELECT (price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS d
        FROM market_prices
        WHERE interval_code = '1d' AND is_canonical
          AND (price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')::date BETWEEN :start AND :end
        GROUP BY (price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
        HAVING count(DISTINCT security_id) >= 2
        ORDER BY d
        """, nativeQuery = true)
    List<Date> findDailyPriceCalendar(LocalDate start, LocalDate end);

    @Query(value = """
        SELECT DISTINCT (price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS d
        FROM market_prices
        WHERE security_id = :securityId AND interval_code = '1d' AND is_canonical
          AND (price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')::date BETWEEN :start AND :end
        ORDER BY d
        """, nativeQuery = true)
    List<Date> findPriceDates(UUID securityId, LocalDate start, LocalDate end);

    default Set<UUID> findPresentPeriodIds(UUID securityId, String statementType) {
        var type = statementType == null ? "" : statementType.trim().toUpperCase(Locale.ROOT);
        return new HashSet<>(findExistingPeriodIds(securityId, type));
    }

    @Query(value = """
            SELECT DISTINCT s.financial_period_id FROM financial_statements s
            WHERE s.security_id=:securityId AND s.is_canonical AND s.is_current
              AND (:statementType='' OR s.statement_type=:statementType)
            """, nativeQuery = true)
    List<UUID> findExistingPeriodIds(UUID securityId, String statementType);

    @Query(value = """
        SELECT p.id, p.fiscal_year, p.period_type, p.end_date
        FROM financial_periods p
        WHERE (p.period_type IN ('Q1','Q2','Q3','Q4') OR p.period_type = 'QUARTER')
          AND p.end_date BETWEEN :start AND :end
        ORDER BY p.end_date
        """, nativeQuery = true)
    List<Map<String, Object>> findPeriodRows(LocalDate start, LocalDate end);

    @Query(value = """
        SELECT p.id as "periodId", p.fiscal_year as "fiscalYear", p.period_type as "periodType",
               p.end_date::text as "endDate", 'MISSING_FINANCIAL_METRICS' as "reason"
        FROM financial_periods p
        WHERE (p.period_type IN ('Q1','Q2','Q3','Q4') OR p.period_type = 'QUARTER')
          AND p.end_date BETWEEN :start AND :end
          AND NOT EXISTS (
            SELECT 1 FROM financial_metrics m
            WHERE m.security_id = :securityId AND (m.financial_period_id = p.id OR m.as_of_date = p.end_date)
          )
        ORDER BY p.end_date
        """, nativeQuery = true)
    List<Map<String, Object>> findMissingMetricRows(LocalDate start, LocalDate end, UUID securityId);

    @Query(value = """
        SELECT count(*) FROM financial_periods p
        WHERE (p.period_type IN ('Q1','Q2','Q3','Q4') OR p.period_type = 'QUARTER')
          AND p.end_date BETWEEN :start AND :end
        """, nativeQuery = true)
    int countTotalFinancialPeriods(LocalDate start, LocalDate end);
}
