package com.hethongdata.taichinh.repository.jpa.market;

import com.hethongdata.taichinh.entity.MarketPriceEntity;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface TrainingQualityQueryRepository extends JpaRepository<MarketPriceEntity, Long> {
  @Query(value = "SELECT id FROM securities WHERE symbol=:symbol FOR UPDATE", nativeQuery = true)
  UUID findSecurityIdForUpdate(String symbol);

  @Query(value = """
        SELECT r.id,r.payload::text body,r.entity_type,r.fetched_at FROM raw_payloads r
        WHERE EXISTS(SELECT 1 FROM market_prices m WHERE m.raw_payload_id=r.id AND m.security_id=:securityId AND m.interval_code='1d')
        """, nativeQuery = true)
  List<Map<String, Object>> findRawPayloadsForSecurityPrices(UUID securityId);

  @Modifying
  @Query(value = """
        UPDATE market_prices SET price_basis='UNADJUSTED',price_metadata=cast(:metadata AS jsonb),first_seen_at=coalesce(first_seen_at,:seen)
        WHERE security_id=:security AND raw_payload_id=:raw AND price_timestamp=:priceTime AND interval_code='1d'
        AND open_price IS NOT DISTINCT FROM cast(:open AS numeric) AND high_price IS NOT DISTINCT FROM cast(:high AS numeric)
        AND low_price IS NOT DISTINCT FROM cast(:low AS numeric) AND close_price=:close AND adjusted_close=:adjusted
        """, nativeQuery = true)
  int updatePriceMetadata(String metadata, Timestamp seen, UUID security, UUID raw, Timestamp priceTime, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, BigDecimal adjusted);

  default int[] batchUpdateMarketPrices(List<Object[]> args) {
    return args.stream().mapToInt(row -> updatePriceMetadata((String) row[0], (Timestamp) row[1], (UUID) row[2], (UUID) row[3], (Timestamp) row[4], (BigDecimal) row[5], (BigDecimal) row[6], (BigDecimal) row[7], (BigDecimal) row[8], (BigDecimal) row[9])).toArray();
  }

  @Modifying
  @Query(value = "UPDATE market_prices SET is_canonical=false WHERE security_id=:securityId AND interval_code='1d' AND is_canonical", nativeQuery = true)
  void demoteCanonicalMarketPrices(UUID securityId);

  @Modifying
  @Query(value = """
        WITH ranked AS (SELECT m.id,row_number() OVER(PARTITION BY m.price_timestamp ORDER BY
         (m.price_basis='UNADJUSTED' AND m.adjusted_close IS NOT NULL) DESC,d.is_official DESC,d.priority,d.id,m.id) n
         FROM market_prices m JOIN data_sources d ON d.id=m.data_source_id JOIN data_versions v ON v.id=m.data_version_id
         WHERE m.security_id=:securityId AND m.interval_code='1d' AND v.status='ACTIVATED')
        UPDATE market_prices m SET is_canonical=true FROM ranked r WHERE m.id=r.id AND r.n=1
        """, nativeQuery = true)
  void promoteCanonicalMarketPrices(UUID securityId);

  @Query(value = """
        SELECT s.id,s.statement_type,p.end_date,r.payload::text body,r.id raw_id FROM financial_statements s
        JOIN financial_periods p ON p.id=s.financial_period_id JOIN raw_payloads r ON r.id=s.raw_payload_id
        WHERE s.security_id=:securityId AND coalesce(s.metadata_provenance->>'contract','')<>'financial.metadata.v1'
        """, nativeQuery = true)
  List<Map<String, Object>> findLegacyFinancialStatements(UUID securityId);

  @Modifying
  @Query(value = "UPDATE financial_statements SET period_basis=:periodBasis,metadata_provenance=cast(:evidenceJson AS jsonb),is_restated=NULL WHERE id=:statementId", nativeQuery = true)
  int updateFinancialStatementMetadata(String periodBasis, String evidenceJson, UUID statementId);

  @Query(value = """
        SELECT se.symbol,se.exchange,count(m.id) FILTER(WHERE m.is_canonical) daily_prices,
        min(m.price_timestamp) FILTER(WHERE m.is_canonical) first_price,max(m.price_timestamp) FILTER(WHERE m.is_canonical) last_price,
        count(m.id) FILTER(WHERE m.is_canonical AND m.adjusted_close IS NULL) missing_adjusted_close,
        count(m.id) FILTER(WHERE m.is_canonical AND m.price_basis='UNKNOWN') unknown_price_basis,
        count(m.id) FILTER(WHERE m.is_canonical AND m.foreign_raw_payload_id IS NOT NULL) foreign_source_days
        FROM securities se LEFT JOIN market_prices m ON m.security_id=se.id AND m.interval_code='1d' GROUP BY se.id ORDER BY se.symbol,se.exchange
        """, nativeQuery = true)
  List<Map<String, Object>> findCoverageSecurities();

  @Query(value = """
        SELECT statement_type,report_scope,period_basis,count(*) count,count(*) FILTER(WHERE published_at IS NULL) missing_published_at,
        count(*) FILTER(WHERE currency IS NULL OR unit_scale IS NULL) missing_units FROM financial_statements
        WHERE is_current AND is_canonical GROUP BY statement_type,report_scope,period_basis
        """, nativeQuery = true)
  List<Map<String, Object>> findCoverageStatements();

  @Query(value = "SELECT count(*) FROM vw_training_statement_inputs_v1 WHERE strict_point_in_time_eligible", nativeQuery = true)
  Long countStrictPointInTimeEligibleItems();
}
