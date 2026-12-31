package com.hethongdata.taichinh.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "security_foreign_observations")
public class SecurityForeignObservationEntity {
    @Id
    private UUID id;

    @Column(name = "data_source_id")
    private Long dataSourceId;

    @Column(name = "data_version_id")
    private UUID dataVersionId;

    @Column(name = "security_id")
    private UUID securityId;

    @Column(name = "trading_date")
    private LocalDate tradingDate;

    @Column(name = "buy_volume")
    private BigDecimal buyVolume;

    @Column(name = "sell_volume")
    private BigDecimal sellVolume;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "source_record", columnDefinition = "jsonb")
    private com.fasterxml.jackson.databind.JsonNode sourceRecord;

    @Column(name = "source_observed_at")
    private Instant sourceObservedAt;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "is_canonical")
    private boolean isCanonical;
}
