package com.hethongdata.taichinh.repository.jpa.macro;

import com.hethongdata.taichinh.entity.macro.MacroSeriesEntity;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface MacroSeriesJpaRepository extends JpaRepository<MacroSeriesEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<MacroSeriesEntity> findByDataSourceIdAndCode(Long sourceId, String code);

    @Query(value = """
            SELECT s.code, s.name, s.country_code, s.frequency, s.unit, count(o.id) AS observation_count,
                   min(o.observation_date) AS first_period_end, max(o.observation_date) AS last_period_end
            FROM macro_series s LEFT JOIN macro_observations o ON o.macro_series_id = s.id AND o.value IS NOT NULL
            WHERE s.country_code = 'VNM' GROUP BY s.id ORDER BY s.code
            """, nativeQuery = true)
    List<Map<String, Object>> vietnamCoverage();

    @Query(value = """
            SELECT min(d) FROM (
              SELECT cast(price_timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh' AS date) d
              FROM market_prices WHERE is_canonical AND interval_code='1d'
              UNION ALL
              SELECT p.start_date FROM financial_periods p JOIN financial_statements s ON s.financial_period_id=p.id
              WHERE s.is_current AND s.is_canonical
            ) x
            """, nativeQuery = true)
    LocalDate findEarliestMarketOrStatementDate();
}
