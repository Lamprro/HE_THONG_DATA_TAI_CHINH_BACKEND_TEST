package com.hethongdata.taichinh.repository.jpa.validation;

import org.springframework.data.domain.Page;
import java.time.Instant;
import com.hethongdata.taichinh.entity.validation.DataVersionEntity;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface DataVersionJpaRepository extends JpaRepository<DataVersionEntity, UUID> {
    Optional<DataVersionEntity> findByIngestionRunId(UUID ingestionRunId);

    List<DataVersionEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<DataVersionEntity> findByDataDomainAndStatusOrderByCreatedAtAsc(String dataDomain, String status);

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select version from DataVersionEntity version where version.id = :id")
    Optional<DataVersionEntity> findByIdForUpdate(@Param("id") UUID id);

    interface VersionRow {
        UUID getId();
        String getDataDomain();
        String getVersionCode();
        String getStatus();
        UUID getParentDataVersionId();
        UUID getIngestionRunId();
        Instant getEffectiveFrom();
        Instant getEffectiveTo();
        Long getRowCount();
        String getChecksumSha256();
        String getNotes();
        Instant getCreatedAt();
        Instant getActivatedAt();
        String getSymbol();
        UUID getBuildRunId();
        Integer getBuildInserted();
        Integer getBuildUpdated();
        Long getBuildSkipped();
    }

    String VERSION_HISTORY_FILTER = """
            where (cast(:id as uuid) is null or t.id = :id) and
              (cast(:runId as uuid) is null or t.ingestion_run_id = :runId) and
              (:status = '' or t.status = :status) and
              (:dataDomain = '' or t.data_domain = :dataDomain) and
              (:search = '' or strpos(lower(concat_ws(' ', t.id, t.ingestion_run_id, t.version_code,
                   t.data_domain, t.notes, t.status, r.request_query_params->>'symbol')), lower(:search)) > 0
                or exists (select 1 from raw_payloads p where p.ingestion_run_id = t.ingestion_run_id
                           and strpos(lower(p.source_symbol), lower(:search)) > 0))
            """;

    @Query(value = """
            select t.id as "id", t.data_domain as "dataDomain",
                   t.version_code as "versionCode", t.status as "status",
                   t.parent_data_version_id as "parentDataVersionId", t.ingestion_run_id as "ingestionRunId",
                   t.effective_from as "effectiveFrom", t.effective_to as "effectiveTo",
                   t.row_count as "rowCount", t.checksum_sha256 as "checksumSha256",
                   t.notes as "notes", t.created_at as "createdAt",
                   t.activated_at as "activatedAt", coalesce((select max(p.source_symbol) from raw_payloads p where p.ingestion_run_id = t.ingestion_run_id), r.request_query_params->>'symbol') as "symbol",
                   b.id as "buildRunId", b.inserted_count as "buildInserted",
                   b.updated_count as "buildUpdated", case when (b.metadata->>'skipped') ~ '^[0-9]+$' then cast(b.metadata->>'skipped' as bigint) end as "buildSkipped"
            from data_versions t
            left join ingestion_runs r on r.id = t.ingestion_run_id
            left join lateral (
                select i.id, i.inserted_count, i.updated_count, i.metadata
                from ingestion_runs i where i.metadata->>'sourceVersionId' = cast(t.id as text)
                order by i.started_at desc nulls last, i.id desc limit 1
            ) b on true
            """ + VERSION_HISTORY_FILTER + " order by t.created_at desc nulls last, t.id desc",
            countQuery = "select count(*) from data_versions t left join ingestion_runs r on r.id = t.ingestion_run_id " + VERSION_HISTORY_FILTER, nativeQuery = true)
    Page<VersionRow> findVersionHistory(
            @Param("id") UUID id, @Param("runId") UUID runId,
            @Param("status") String status, @Param("dataDomain") String dataDomain,
            @Param("search") String search, Pageable pageable);
}
