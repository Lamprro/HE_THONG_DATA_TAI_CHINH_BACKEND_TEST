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

public interface SupplementaryDataJpaRepository extends JpaRepository<MarketPriceEntity, Long> {
  @Query(value = "SELECT count(*) FROM validation_results WHERE raw_payload_id=:rawPayloadId AND rule_code=:ruleCode AND result_status='PASS'", nativeQuery = true)
  int countPassedValidationResults(UUID rawPayloadId, String ruleCode);

  @Query(value = "SELECT id FROM securities WHERE upper(symbol)=upper(:symbol) FOR UPDATE", nativeQuery = true)
  List<UUID> findSecurityIdsBySymbolForUpdate(String symbol);

  @Query(value = "SELECT count(*) FROM security_foreign_observations WHERE raw_payload_id=:rawPayloadId", nativeQuery = true)
  int countForeignObservationsByRawId(UUID rawPayloadId);

  @Modifying
  @Query(value = """
        INSERT INTO security_foreign_observations(id,security_id,trading_date,data_source_id,raw_payload_id,data_version_id,buy_volume,sell_volume,source_observed_at,source_record)
        VALUES(:id,:security,:day,:source,:raw,:version,:buy,:sell,:observed,cast(:sourceRecord AS jsonb)) ON CONFLICT(raw_payload_id,security_id,trading_date) DO NOTHING
        """, nativeQuery = true)
  int insertForeignObservation(UUID id, UUID security, LocalDate day, Long source, UUID raw, UUID version, BigDecimal buy, BigDecimal sell, Timestamp observed, String sourceRecord);

  default void batchInsertForeignObservations(List<Object[]> args) {
    for (var row : args) {
      insertForeignObservation((UUID) row[0], (UUID) row[1], (LocalDate) row[2], (Long) row[3], (UUID) row[4], (UUID) row[5], (BigDecimal) row[6], (BigDecimal) row[7], (Timestamp) row[8], (String) row[9]);
    }
  }

  default void reconcileForeignObservations(UUID securityId, UUID rawPayloadId) {
    demoteReconcileforeignobservations(securityId, rawPayloadId);
    promoteReconcileforeignobservations(securityId, rawPayloadId);
  }

  @Modifying
  @Query(value = """
        UPDATE security_foreign_observations f SET is_canonical=false WHERE f.security_id=:securityId AND f.is_canonical
        AND EXISTS(SELECT 1 FROM security_foreign_observations n WHERE n.raw_payload_id=:rawPayloadId AND n.trading_date=f.trading_date)
        """, nativeQuery = true)
  void demoteReconcileforeignobservations(UUID securityId, UUID rawPayloadId);

  @Modifying
  @Query(value = """
        WITH winners AS (SELECT f.id,row_number() OVER(PARTITION BY f.trading_date ORDER BY d.is_official DESC,d.priority,d.id,f.source_observed_at DESC,f.created_at DESC,f.id) AS position
        FROM security_foreign_observations f JOIN data_sources d ON d.id=f.data_source_id WHERE f.security_id=:securityId
        AND EXISTS(SELECT 1 FROM security_foreign_observations n WHERE n.raw_payload_id=:rawPayloadId AND n.trading_date=f.trading_date))
        UPDATE security_foreign_observations f SET is_canonical=true FROM winners w WHERE w.position=1 AND w.id=f.id
        """, nativeQuery = true)
  void promoteReconcileforeignobservations(UUID securityId, UUID rawPayloadId);

  @Modifying
  @Query(value = """
        UPDATE market_prices m SET foreign_buy_volume=f.buy_volume,foreign_sell_volume=f.sell_volume,
         foreign_data_source_id=f.data_source_id,foreign_raw_payload_id=f.raw_payload_id,foreign_data_version_id=f.data_version_id
        FROM security_foreign_observations f WHERE m.security_id=:securityId AND m.security_id=f.security_id AND m.interval_code='1d'
        AND f.is_canonical AND (m.price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')::date=f.trading_date
        AND (m.foreign_raw_payload_id IS DISTINCT FROM f.raw_payload_id OR m.foreign_buy_volume IS DISTINCT FROM f.buy_volume OR m.foreign_sell_volume IS DISTINCT FROM f.sell_volume)
        """, nativeQuery = true)
  void syncMarketPriceForeignVolumes(UUID securityId);

  @Modifying
  @Query(value = """
        INSERT INTO security_reference_observations(id,security_id,data_source_id,raw_payload_id,data_version_id,observed_at,industry_name,outstanding_shares,current_venue_listing_date,delisted_date,listing_status,source_record)
        VALUES(:id,:securityId,:dataSourceId,:rawPayloadId,:dataVersionId,:observedAt,:industryName,:outstandingShares,:listedDate,:delistedDate,:listingStatus,cast(:sourceRecordJson AS jsonb)) ON CONFLICT(raw_payload_id) DO NOTHING
        """, nativeQuery = true)
  int insertReferenceObservation(
      UUID id, UUID securityId, Long dataSourceId, UUID rawPayloadId, UUID dataVersionId,
      Timestamp observedAt, String industryName, BigDecimal outstandingShares,
      LocalDate listedDate, LocalDate delistedDate, String listingStatus, String sourceRecordJson);
}
