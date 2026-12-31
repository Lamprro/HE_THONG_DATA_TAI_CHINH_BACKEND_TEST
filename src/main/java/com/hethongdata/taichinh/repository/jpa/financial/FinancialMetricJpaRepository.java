package com.hethongdata.taichinh.repository.jpa.financial;

import com.hethongdata.taichinh.entity.FinancialStatementEntity;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface FinancialMetricJpaRepository extends JpaRepository<FinancialStatementEntity, UUID> {
  @Query(value = "SELECT id,company_id FROM securities WHERE upper(symbol)=upper(:symbol)", nativeQuery = true)
  List<Map<String, Object>> findSecurityCompanyBySymbol(String symbol);

  @Query(value = "SELECT id,company_id FROM securities WHERE upper(symbol)=upper(:symbol) AND exchange=upper(:exchange)", nativeQuery = true)
  List<Map<String, Object>> findSecurityCompany(String symbol, String exchange);

  @Query(value = "SELECT id FROM companies WHERE id=:companyId FOR UPDATE", nativeQuery = true)
  UUID lockCompanyForUpdate(UUID companyId);

  @Query(value = "SELECT count(*) FROM financial_metrics WHERE raw_payload_id=:rawId AND calculation_version=:calculationVersion", nativeQuery = true)
  int countMetricsByRawId(UUID rawId, String calculationVersion);

  @Query(value = "SELECT id FROM metric_definitions WHERE code=:code", nativeQuery = true)
  Long findMetricDefinitionIdByCode(String code);

  @Modifying
  @Query(value = """
          INSERT INTO financial_metrics(company_id,security_id,metric_definition_id,as_of_date,value,
              data_source_id,raw_payload_id,data_version_id,is_derived,is_canonical,calculation_version,
              quality_status,input_snapshot,calculation_key)
          VALUES (:company,:security,:definition,:date,:value,:source,:raw,:version,false,false,'provider-ratio-v1','VALID',cast(:snapshot AS jsonb),:calculationKey)
          ON CONFLICT (calculation_key) WHERE calculation_key IS NOT NULL DO NOTHING
          """, nativeQuery = true)
  int insertProviderRatio(UUID company, UUID security, Long definition, LocalDate date, BigDecimal value, Long source, UUID raw, UUID version, String snapshot, String calculationKey);

  default void batchInsertProviderRatios(List<Object[]> parameters) {
    for (var row : parameters) {
      insertProviderRatio((UUID) row[0], (UUID) row[1], (Long) row[2], (LocalDate) row[3], (BigDecimal) row[4], (Long) row[5], (UUID) row[6], (UUID) row[7], (String) row[8], (String) row[9]);
    }
  }

  default void reconcileBatch(UUID company, UUID incomingRaw) {
    demoteReconcilebatch(company, incomingRaw);
    promoteReconcilebatch(company, incomingRaw);
  }

  @Modifying
  @Query(value = """
        UPDATE financial_metrics m SET is_canonical=false
        WHERE m.company_id=:company AND m.is_canonical AND EXISTS
         (SELECT 1 FROM financial_metrics incoming WHERE incoming.raw_payload_id=:incomingRaw
          AND incoming.metric_definition_id=m.metric_definition_id AND incoming.as_of_date=m.as_of_date)
        """, nativeQuery = true)
  void demoteReconcilebatch(UUID company, UUID incomingRaw);

  @Modifying
  @Query(value = """
        WITH ranked AS (
         SELECT m.id,row_number() OVER(PARTITION BY m.metric_definition_id,m.as_of_date
         ORDER BY d.is_official DESC NULLS LAST,d.priority ASC NULLS LAST,d.id ASC NULLS LAST,
         coalesce(r.fetched_at,m.created_at) DESC,m.created_at DESC,m.id) AS position
         FROM financial_metrics m LEFT JOIN data_sources d ON d.id=m.data_source_id
         LEFT JOIN raw_payloads r ON r.id=m.raw_payload_id
         WHERE m.company_id=:company AND m.quality_status='VALID'
         AND (m.calculation_version IS NULL OR m.calculation_version <> 'historical-actual-ratios-v1'
             OR EXISTS (SELECT 1 FROM financial_statements source_statement
                 WHERE source_statement.id::text = m.input_snapshot->>'statementId'
                   AND source_statement.company_id = m.company_id
                   AND source_statement.financial_period_id = m.financial_period_id
                   AND source_statement.is_current AND source_statement.is_canonical))
         AND EXISTS
         (SELECT 1 FROM financial_metrics incoming WHERE incoming.raw_payload_id=:incomingRaw
          AND incoming.metric_definition_id=m.metric_definition_id AND incoming.as_of_date=m.as_of_date)
        )
        UPDATE financial_metrics m SET is_canonical=true FROM ranked w WHERE w.position=1 AND w.id=m.id
        """, nativeQuery = true)
  void promoteReconcilebatch(UUID company, UUID incomingRaw);

  default void reconcile(UUID company, Long definition, LocalDate date) {
    var winners = findCanonicalWinner(company, definition, date);
    if (winners.isEmpty()) return;
    demotePrevious(company, definition, date);
    promoteWinner(winners.getFirst());
  }

  @Query(value = """
        SELECT m.id FROM financial_metrics m LEFT JOIN data_sources d ON d.id=m.data_source_id
        LEFT JOIN raw_payloads r ON r.id=m.raw_payload_id
        WHERE m.company_id=:company AND m.metric_definition_id=:definition AND m.as_of_date=:date
         AND (m.quality_status='VALID' OR (m.quality_status='WARNING' AND m.calculation_version='historical-actual-ratios-v1'))
         AND (m.calculation_version IS NULL OR m.calculation_version <> 'historical-actual-ratios-v1'
             OR (EXISTS (SELECT 1 FROM financial_statements source_statement
                 WHERE source_statement.id::text = m.input_snapshot->>'statementId'
                   AND source_statement.company_id = m.company_id
                   AND source_statement.financial_period_id = m.financial_period_id
                   AND source_statement.is_current AND source_statement.is_canonical)
             AND (m.input_snapshot->>'priorStatementId' IS NULL
             OR EXISTS (SELECT 1 FROM financial_statements prior_statement
                 WHERE prior_statement.id::text = m.input_snapshot->>'priorStatementId'
                   AND prior_statement.company_id = m.company_id
                   AND prior_statement.is_current AND prior_statement.is_canonical))))
        ORDER BY d.is_official DESC NULLS LAST,d.priority ASC NULLS LAST,d.id ASC NULLS LAST,
            coalesce(r.fetched_at,m.created_at) DESC,m.created_at DESC,m.id LIMIT 1
        """, nativeQuery = true)
  List<UUID> findCanonicalWinner(UUID company, Long definition, LocalDate date);

  @Modifying
  @Query(value = "UPDATE financial_metrics SET is_canonical=false WHERE company_id=:company AND metric_definition_id=:definition AND as_of_date=:date AND is_canonical", nativeQuery = true)
  void demotePrevious(UUID company, Long definition, LocalDate date);

  @Modifying
  @Query(value = "UPDATE financial_metrics SET is_canonical=true WHERE id=:id", nativeQuery = true)
  void promoteWinner(UUID id);

  @Query(value = """
        SELECT s.id,s.company_id,s.security_id,s.financial_period_id,s.data_source_id,s.raw_payload_id,
            s.data_version_id,s.statement_type,s.report_scope,i.id AS item_id,i.item_code,i.value*s.unit_scale AS amount,
            s.currency,s.period_basis,p.start_date,p.end_date,p.period_type,coalesce(s.published_at,r.fetched_at,s.created_at)::text available
        FROM financial_statements s JOIN financial_periods p ON p.id=s.financial_period_id
        JOIN financial_statement_items i ON i.financial_statement_id=s.id
        JOIN raw_payloads r ON r.id=s.raw_payload_id
        JOIN data_versions v ON v.id=s.data_version_id AND v.ingestion_run_id=r.ingestion_run_id
        WHERE s.security_id=:securityId AND s.is_current AND s.is_canonical AND s.unit_scale>0
            AND v.data_domain='FINANCIAL_STATEMENT' AND v.status='ACTIVATED'
            AND s.currency='VND' AND i.unit='VND' AND i.value IS NOT NULL
            AND s.statement_type IN ('BALANCE_SHEET','INCOME_STATEMENT')
            AND p.end_date BETWEEN :startDate AND :endDate AND p.period_type IN ('Q1','Q2','Q3','Q4')
        ORDER BY p.end_date,s.statement_type,s.report_scope,i.item_code,i.id
        """, nativeQuery = true)
  List<Map<String, Object>> findStatementItemActuals(UUID securityId, LocalDate startDate, LocalDate endDate);

  @Modifying
  @Query(value = """
        INSERT INTO financial_metrics(company_id,security_id,financial_period_id,metric_definition_id,as_of_date,
            value,value_text,data_source_id,raw_payload_id,data_version_id,is_derived,is_canonical,calculation_version,
            quality_status,input_snapshot,calculation_key)
        VALUES (:companyId,:securityId,:periodId,:definitionId,:asOfDate,:value,:valueText,:dataSourceId,:rawPayloadId,:dataVersionId,true,false,'historical-actual-ratios-v1',:qualityStatus,cast(:inputSnapshotJson AS jsonb),:calculationKey)
        ON CONFLICT (calculation_key) WHERE calculation_key IS NOT NULL DO NOTHING
        """, nativeQuery = true)
  int insertHistoricalActualRatio(
      UUID companyId,
      UUID securityId,
      UUID periodId,
      Long definitionId,
      LocalDate asOfDate,
      BigDecimal value,
      String valueText,
      Long dataSourceId,
      UUID rawPayloadId,
      UUID dataVersionId,
      String qualityStatus,
      String inputSnapshotJson,
      String calculationKey);

  @Query(value = """
        SELECT DISTINCT s.symbol,s.exchange FROM securities s
        JOIN financial_statements f ON f.security_id=s.id
        WHERE f.is_current AND f.is_canonical ORDER BY s.symbol,s.exchange
        """, nativeQuery = true)
  List<Map<String, Object>> findListingsWithStatements();
}
