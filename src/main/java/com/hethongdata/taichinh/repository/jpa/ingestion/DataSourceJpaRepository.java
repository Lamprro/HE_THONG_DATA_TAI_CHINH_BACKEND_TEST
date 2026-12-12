package com.hethongdata.taichinh.repository.jpa.ingestion;

import com.hethongdata.taichinh.entity.ingestion.DataSourceEntity;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface DataSourceJpaRepository extends JpaRepository<DataSourceEntity, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select source from DataSourceEntity source where source.id = :id")
    Optional<DataSourceEntity> findByIdForUpdate(@Param("id") Long id);

    Optional<DataSourceEntity> findByCodeIgnoreCase(String code);

    @Query(
            """
            SELECT source FROM DataSourceEntity source
            WHERE source.active = true
              AND (LOWER(source.code) = LOWER(:provider) OR LOWER(source.provider) = LOWER(:provider))
            ORDER BY CASE WHEN LOWER(source.code) = LOWER(:provider) THEN 0 ELSE 1 END, source.priority, source.id
            """)
    List<DataSourceEntity> findActiveByProvider(@Param("provider") String provider);
}
