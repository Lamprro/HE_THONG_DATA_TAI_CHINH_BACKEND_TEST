package com.hethongdata.taichinh.repository.jpa.forecast;

import com.hethongdata.taichinh.entity.master.SecurityEntity;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ForecastContextQueryRepository extends JpaRepository<SecurityEntity, UUID> {
  @Query(value = """
        SELECT s.company_id,s.symbol,c.legal_name,c.industry_name
        FROM securities s JOIN companies c ON c.id=s.company_id WHERE s.id=:securityId
        """, nativeQuery = true)
  List<Map<String, Object>> findSecurityCompanyById(UUID securityId);

  @Query(value = """
        SELECT i.id,s.statement_type,i.item_code,i.value*s.unit_scale AS amount,s.currency,p.start_date,p.end_date,
            p.period_type,s.report_scope,GREATEST(s.created_at,i.created_at,s.published_at)::text AS available_at,
            CASE WHEN s.published_at IS NULL THEN 'OBSERVED_INGESTION' ELSE 'PUBLISHED_AT_AND_OBSERVED_INGESTION' END AS availability_source,
            s.period_basis,s.metadata_provenance::text
        FROM financial_statement_items i JOIN financial_statements s ON s.id=i.financial_statement_id
        JOIN financial_periods p ON p.id=s.financial_period_id
        WHERE s.company_id=:companyId AND s.security_id=:securityId AND s.is_current AND s.is_canonical
            AND s.currency='VND' AND s.unit_scale>0 AND i.unit='VND' AND i.value IS NOT NULL
            AND p.end_date BETWEEN :start AND :asOfDate
            AND s.created_at<:cutoff AND i.created_at<:cutoff
            AND (s.published_at IS NULL OR s.published_at<:cutoff)
            AND (NOT :strict OR s.published_at IS NOT NULL)
            AND p.period_type IN ('Q1','Q2','Q3','Q4')
            AND ((s.statement_type='INCOME_STATEMENT' AND i.item_code IN ('NET_PROFIT_AFTER_TAX','PRETAX_PROFIT'))
                OR (s.statement_type='BALANCE_SHEET' AND i.item_code IN ('TOTAL_ASSETS','OWNERS_EQUITY',
                    'LIABILITIES','CURRENT_ASSETS','SHORT_TERM_LIABILITIES','CASH_AND_CASH_EQUIVALENTS'))
                OR (s.statement_type='CASH_FLOW' AND i.item_code IN ('NET_CASHFLOW_FROM_OPERATING_ACTIVITIES',
                    'NET_CASHFLOW_FROM_INVESTING_ACTIVITIES','NET_CASHFLOW_FROM_FINANCING_ACTIVITIES')))
        ORDER BY p.end_date,s.statement_type,i.item_code,i.id
        """, nativeQuery = true)
  List<Map<String, Object>> findStatementItemSourcePoints(
      UUID companyId, UUID securityId, LocalDate start, LocalDate asOfDate, Timestamp cutoff, boolean strict);

  @Query(value = """
        SELECT id,close_price,(price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS d,created_at::text,raw_payload_id,data_version_id
        FROM market_prices WHERE security_id=:securityId AND is_canonical AND interval_code='1d'
            AND close_price>0 AND price_timestamp<:cutoff AND created_at<:cutoff
        ORDER BY price_timestamp DESC,id DESC LIMIT 60
        """, nativeQuery = true)
  List<Map<String, Object>> findMarketPriceSourcePoints(UUID securityId, Timestamp cutoff);

  @Query(value = """
        SELECT m.id,d.code,m.value,d.unit,m.as_of_date,m.created_at::text
        FROM financial_metrics m JOIN metric_definitions d ON d.id=m.metric_definition_id
        WHERE m.company_id=:companyId AND m.security_id=:securityId AND m.is_canonical AND m.quality_status='VALID'
         AND (m.calculation_version IS NULL OR m.calculation_version <> 'historical-actual-ratios-v1'
             OR EXISTS (SELECT 1 FROM financial_statements source_statement
                 WHERE source_statement.id::text = m.input_snapshot->>'statementId'
                   AND source_statement.company_id = m.company_id
                   AND source_statement.financial_period_id = m.financial_period_id
                   AND source_statement.is_current AND source_statement.is_canonical))
            AND m.value IS NOT NULL AND m.as_of_date BETWEEN :startDate AND :endDate AND m.created_at<:cutoff
        ORDER BY m.as_of_date DESC,d.code,m.id LIMIT 100
        """, nativeQuery = true)
  List<Map<String, Object>> findFinancialMetricSourcePoints(
      UUID companyId, UUID securityId, LocalDate startDate, LocalDate endDate, Timestamp cutoff);

  @Query(value = """
        SELECT o.id,s.code,o.value,s.unit,o.observation_date,s.frequency,o.created_at::text
        FROM macro_observations o JOIN macro_series s ON s.id=o.macro_series_id
        WHERE s.is_active AND s.country_code='VNM' AND o.value IS NOT NULL AND o.observation_date BETWEEN :startDate AND :endDate AND o.created_at<:cutoff
        ORDER BY o.observation_date DESC,s.code,o.id DESC LIMIT 120
        """, nativeQuery = true)
  List<Map<String, Object>> findMacroObservationSourcePoints(
      LocalDate startDate, LocalDate endDate, Timestamp cutoff);

  @Query(value = """
        SELECT s.id,s.company_id,s.symbol,c.legal_name FROM securities s JOIN companies c ON
        c.id=s.company_id ORDER BY s.symbol LIMIT :limit
        """, nativeQuery = true)
  List<Map<String, Object>> findSecuritiesOptions(int limit);

  @Query(value = """
        SELECT m.id,d.code,m.value,d.unit,m.as_of_date,m.is_derived,m.is_canonical,m.quality_status,m.calculation_version,m.input_snapshot::text
        FROM financial_metrics m JOIN metric_definitions d ON d.id=m.metric_definition_id
        WHERE m.security_id=:securityId ORDER BY m.created_at DESC,m.id LIMIT :limit
        """, nativeQuery = true)
  List<Map<String, Object>> findStoredMetrics(UUID securityId, int limit);

  default void lockFinancialRatios(UUID securityId) {
    lockRatioKey("financial-ratios:" + securityId);
  }

  @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key,0))", nativeQuery = true)
  Integer lockRatioKey(String key);

  @Query(value = """
        SELECT s.financial_period_id,s.data_source_id,s.data_version_id,s.raw_payload_id
        FROM financial_statement_items i JOIN financial_statements s ON s.id=i.financial_statement_id
        WHERE i.id=:itemId
        """, nativeQuery = true)
  List<Map<String, Object>> findStatementSourceByItemId(UUID itemId);

  @Query(value = "SELECT id,unit FROM metric_definitions WHERE code=:code", nativeQuery = true)
  List<Map<String, Object>> findMetricDefinitionByCode(String code);

  default int insertCalculatedMetric(
      UUID companyId,
      UUID securityId,
      UUID financialPeriodId,
      Long metricDefinitionId,
      LocalDate asOfDate,
      BigDecimal value,
      Long dataSourceId,
      UUID rawPayloadId,
      UUID dataVersionId,
      String inputSnapshotJson,
      String calculationKey) {
    return insertCalculatedMetric(UUID.randomUUID(), companyId, securityId, financialPeriodId, metricDefinitionId, asOfDate,
        value, dataSourceId, rawPayloadId, dataVersionId, inputSnapshotJson, calculationKey);
  }

  @Modifying
  @Query(value = """
        INSERT INTO financial_metrics(id,company_id,security_id,financial_period_id,metric_definition_id,as_of_date,
            value,data_source_id,raw_payload_id,data_version_id,is_derived,is_canonical,calculation_version,quality_status,input_snapshot,calculation_key)
        VALUES (:id,:companyId,:securityId,:financialPeriodId,:metricDefinitionId,:asOfDate,:value,:dataSourceId,:rawPayloadId,:dataVersionId,true,false,'balance-ratios-v1','WARNING',cast(:inputSnapshotJson AS jsonb),:calculationKey)
        ON CONFLICT (calculation_key) WHERE calculation_key IS NOT NULL DO NOTHING
        """, nativeQuery = true)
  int insertCalculatedMetric(UUID id,
      UUID companyId,
      UUID securityId,
      UUID financialPeriodId,
      Long metricDefinitionId,
      LocalDate asOfDate,
      BigDecimal value,
      Long dataSourceId,
      UUID rawPayloadId,
      UUID dataVersionId,
      String inputSnapshotJson,
      String calculationKey);

  @Query(value = """
        SELECT s.code,s.frequency,max(o.observation_date) latest_date,
            count(o.id) FILTER (WHERE o.observation_date>=:fromDate) window_count
        FROM macro_series s LEFT JOIN macro_observations o ON o.macro_series_id=s.id
            AND o.value IS NOT NULL AND o.observation_date<=:toDate AND o.created_at<:cutoff
        WHERE s.is_active AND s.country_code='VNM'
        GROUP BY s.id,s.code,s.frequency ORDER BY s.code
        """, nativeQuery = true)
  List<Map<String, Object>> findMacroSeriesCoverage(LocalDate fromDate, LocalDate toDate, Timestamp cutoff);

  @Query(value = """
        SELECT ingestion_run_id FROM data_versions WHERE id=:versionId AND status='ACTIVATED' AND data_domain='MARKET_PRICE'
        """, nativeQuery = true)
  List<Map<String, Object>> findActivatedMarketPriceDataVersion(UUID versionId);

  @Query(value = """
        SELECT r.payload::text AS body,r.entity_type,r.source_symbol,r.fetched_at,r.ingestion_run_id,d.provider
        FROM raw_payloads r JOIN data_sources d ON d.id=r.data_source_id WHERE r.id=:rawId
        """, nativeQuery = true)
  List<Map<String, Object>> findRawPayloadWithDataSource(UUID rawId);
}
