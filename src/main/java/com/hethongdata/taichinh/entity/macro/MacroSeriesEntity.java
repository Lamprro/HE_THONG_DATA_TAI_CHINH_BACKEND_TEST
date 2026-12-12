package com.hethongdata.taichinh.entity.macro;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "macro_series")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MacroSeriesEntity {
    @Id @UuidGenerator
    private UUID id;
    @Column(name = "data_source_id")
    private Long dataSourceId;
    private String code;
    private String name;
    @Column(name = "country_code")
    private String countryCode;
    private String frequency;
    private String unit;
    private String description;
    @Column(name = "is_active")
    private boolean isActive;
    @Column(name = "created_at")
    private Instant createdAt;

    public static MacroSeriesEntity create(Long sourceId, String code, String name,
            String countryCode, String frequency, String unit, String description) {
        var series = new MacroSeriesEntity();
        series.dataSourceId = sourceId;
        series.code = code;
        series.name = name;
        series.countryCode = countryCode;
        series.frequency = frequency;
        series.unit = unit;
        series.description = description;
        series.isActive = true;
        series.createdAt = Instant.now();
        return series;
    }
}
