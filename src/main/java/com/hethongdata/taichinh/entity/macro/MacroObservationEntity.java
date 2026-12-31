package com.hethongdata.taichinh.entity.macro;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "macro_observations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MacroObservationEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "macro_series_id")
    private UUID macroSeriesId;
    @Column(name = "observation_date")
    private LocalDate observationDate;
    private BigDecimal value;

    @Column(name = "value_text", insertable = false, updatable = false)
    private String valueText;
    @Column(name = "raw_payload_id")
    private UUID rawPayloadId;
    @Column(name = "data_version_id")
    private UUID dataVersionId;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;

    public static MacroObservationEntity create(UUID seriesId, LocalDate date, BigDecimal value,
            UUID rawPayloadId, UUID versionId) {
        var record = new MacroObservationEntity();
        record.macroSeriesId = seriesId;
        record.observationDate = date;
        record.replace(value, rawPayloadId, versionId);
        record.createdAt = record.updatedAt;
        return record;
    }

    public void replace(BigDecimal value, UUID rawPayloadId, UUID versionId) {
        boolean firstValue = this.value == null && value != null;
        this.value = value;
        this.rawPayloadId = rawPayloadId;
        this.dataVersionId = versionId;
        updatedAt = Instant.now();
        // Forecasts read created_at as the moment the value became known.
        if (firstValue) createdAt = updatedAt;
    }
}
