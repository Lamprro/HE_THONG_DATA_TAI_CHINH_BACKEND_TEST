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
@Table(name = "security_reference_observations")
public class SecurityReferenceObservationEntity {
    @Id
    private UUID id;

    @Column(name = "data_source_id")
    private Long dataSourceId;

    @Column(name = "data_version_id")
    private UUID dataVersionId;

    @Column(name = "security_id")
    private UUID securityId;

    @Column(name = "observed_at")
    private Instant observedAt;

    @Column(name = "source_effective_at")
    private Instant sourceEffectiveAt;

    @Column(name = "industry_name")
    private String industryName;

    @Column(name = "listing_status")
    private String listingStatus;

    @Column(name = "outstanding_shares")
    private BigDecimal outstandingShares;

    @Column(name = "current_venue_listing_date")
    private LocalDate currentVenueListingDate;

    @Column(name = "delisted_date")
    private LocalDate delistedDate;
}
