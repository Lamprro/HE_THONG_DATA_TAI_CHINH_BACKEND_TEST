package com.hethongdata.taichinh.repository.jpa.macro;

import com.hethongdata.taichinh.entity.macro.MacroObservationEntity;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface MacroObservationJpaRepository extends JpaRepository<MacroObservationEntity, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<MacroObservationEntity> findByMacroSeriesIdAndObservationDate(UUID seriesId, LocalDate date);
}
