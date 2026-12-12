package com.hethongdata.taichinh.entity.validation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "data_versions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DataVersionEntity {

    @Id
    @UuidGenerator
    @Column(name = "id")
    private UUID id;

    @Column(name = "data_domain")
    private String dataDomain;

    @Column(name = "version_code")
    private String versionCode;

    @Column(name = "status")
    private String status;

    @Column(name = "parent_data_version_id")
    private UUID parentDataVersionId;

    @Column(name = "ingestion_run_id")
    private UUID ingestionRunId;

    @Column(name = "effective_from")
    private Instant effectiveFrom;

    @Column(name = "effective_to")
    private Instant effectiveTo;

    @Column(name = "row_count")
    private Long rowCount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "checksum_sha256", columnDefinition = "char(64)")
    private String checksumSha256;

    @Column(name = "notes")
    private String notes;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "activated_at")
    private Instant activatedAt;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "reviewed_by_user_id")
    private UUID reviewedByUserId;

    public void holdForReview(String detail) {
        if (!"ACTIVE".equals(status) || reviewedAt != null) {
            throw new IllegalStateException("Version cannot be held for source review");
        }
        status = "PENDING_REVIEW";
        notes = detail;
    }

    public void decideReview(UUID userId, boolean accept, String reason) {
        if (!"PENDING_REVIEW".equals(status)) {
            throw new IllegalStateException("Only PENDING_REVIEW versions can be reviewed");
        }
        reviewedAt = Instant.now();
        reviewedByUserId = userId;
        notes = reason;
        status = accept ? "ACTIVE" : "REJECTED";
        if (!accept) effectiveTo = reviewedAt;
    }

    /**
     * Creates the single accepted clean-data version for a fully validated ingestion run.
     *
     * <p>The checksum represents the ordered collection of raw payloads in the run, not one raw
     * payload.
     */
    public static DataVersionEntity acceptedForRun(
            String dataDomain, UUID ingestionRunId, long rawPayloadCount, String checksum) {
        DataVersionEntity entity = new DataVersionEntity();
        entity.dataDomain = dataDomain;
        entity.versionCode = "RUN-" + ingestionRunId;
        entity.status = "ACTIVE";
        entity.ingestionRunId = ingestionRunId;
        entity.rowCount = rawPayloadCount;
        entity.checksumSha256 = checksum;
        entity.effectiveFrom = Instant.now();
        entity.createdAt = entity.effectiveFrom;
        entity.notes = "Created after all raw payloads in the ingestion run passed validation";
        return entity;
    }

    /** Marks a validated batch as consumed by its downstream workflow. */
    public void markActivated() {
        if (!"ACTIVE".equals(status)) {
            throw new IllegalStateException("Only ACTIVE data versions can be activated");
        }
        status = "ACTIVATED";
        activatedAt = Instant.now();
    }

    /** Permanently removes a batch from the downstream build queue after a materialization error. */
    public void markRejected(String reason) {
        if (!"ACTIVE".equals(status)) {
            throw new IllegalStateException("Only ACTIVE data versions can be rejected");
        }
        status = "REJECTED";
        effectiveTo = Instant.now();
        notes = reason == null || reason.isBlank()
                ? "Rejected by the data processing workflow"
                : reason.substring(0, Math.min(reason.length(), 4000));
    }
}
