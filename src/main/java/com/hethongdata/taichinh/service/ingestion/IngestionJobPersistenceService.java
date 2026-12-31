package com.hethongdata.taichinh.service.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.common.AppParams;
import com.hethongdata.taichinh.entity.ingestion.DataSourceEntity;
import com.hethongdata.taichinh.entity.ingestion.IngestionJobEntity;
import com.hethongdata.taichinh.repository.jpa.ingestion.DataSourceJpaRepository;
import com.hethongdata.taichinh.repository.jpa.ingestion.IngestionJobJpaRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class IngestionJobPersistenceService {

    private final IngestionJobJpaRepository ingestionJobs;
    private final DataSourceJpaRepository dataSources;

    public IngestionJobPersistenceService(
            IngestionJobJpaRepository ingestionJobs, DataSourceJpaRepository dataSources) {
        this.ingestionJobs = ingestionJobs;
        this.dataSources = dataSources;
    }

    @Transactional
    public IngestionJobEntity create(
            String dataSourceCode,
            String code,
            String name,
            String datasetType,
            String cronExpression,
            JsonNode parameters,
            short maxRetries,
            int timeoutSeconds,
            boolean active) {
        DataSourceEntity source =
                dataSources
                        .findByCodeIgnoreCase(dataSourceCode)
                        .filter(DataSourceEntity::isActive)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "No active data source with code "
                                                        + dataSourceCode));
        IngestionJobEntity entity =
                IngestionJobEntity.create(
                        source,
                        code,
                        name,
                        datasetType,
                        cronExpression,
                        parameters,
                        maxRetries,
                        timeoutSeconds,
                        active);
        return ingestionJobs.save(entity);
    }

    /** Idempotent write used by the versioned job catalog during controlled seeding. */
    @Transactional
    public IngestionJobEntity upsert(
            String dataSourceCode,
            String code,
            String name,
            String datasetType,
            String cronExpression,
            JsonNode parameters,
            short maxRetries,
            int timeoutSeconds,
            boolean active) {
        DataSourceEntity source =
                dataSources
                        .findByCodeIgnoreCase(dataSourceCode)
                        .filter(DataSourceEntity::isActive)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "No active data source with code "
                                                        + dataSourceCode));
        IngestionJobEntity entity =
                ingestionJobs
                        .findByCodeIgnoreCase(code)
                        .orElseGet(
                                () ->
                                        IngestionJobEntity.create(
                                                source,
                                                code,
                                                name,
                                                datasetType,
                                                cronExpression,
                                                parameters,
                                                maxRetries,
                                                timeoutSeconds,
                                                active));
        entity.refreshDefinition(
                source,
                name,
                datasetType,
                cronExpression,
                parameters,
                maxRetries,
                timeoutSeconds,
                active);
        return ingestionJobs.save(entity);
    }

    @Transactional(readOnly = true)
    public Optional<IngestionJobEntity> findById(UUID id) {
        return ingestionJobs.findById(id);
    }

    public List<IngestionJobEntity> findActiveEntities() {
        return ingestionJobs.findByActiveTrue();
    }

    public List<IngestionJobEntity> findAllEntities() {
        return ingestionJobs.findAll(org.springframework.data.domain.Sort.by("code"));
    }

    public Optional<IngestionJobEntity> findEntityById(UUID id) {
        return ingestionJobs.findById(id);
    }

    @Transactional
    public IngestionJobEntity setActive(UUID id, boolean active) {
        IngestionJobEntity entity =
                ingestionJobs
                        .findById(id)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Ingestion job not found: " + id));
        // A manually re-enabled job must start with a fresh durable budget after automatic
        // disablement.
        if (active && entity.getMaxRetries() == 0) {
            entity.setMaxRetries(AppParams.DEFAULT_MAX_RETRIES);
        }
        entity.setActive(active);
        return ingestionJobs.save(entity);
    }

    @Transactional
    public void disableAfterRetryBudgetExhausted(UUID id) {
        IngestionJobEntity entity =
                ingestionJobs
                        .findById(id)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Ingestion job not found: " + id));
        entity.disableAfterRetryBudgetExhausted();
        ingestionJobs.save(entity);
    }

    public boolean isDisabled(String code) {
        return ingestionJobs.findByCodeIgnoreCase(code).filter(job -> !job.isActive()).isPresent();
    }

    /** One-time initialization of every definition; inactive jobs retain their inactive status. */
    @Transactional
    public int initializeAllRetryBudgets(short maxRetries) {
        List<IngestionJobEntity> jobs = ingestionJobs.findAll();
        jobs.forEach(job -> job.setMaxRetries(maxRetries));
        ingestionJobs.saveAll(jobs);
        return jobs.size();
    }

    /**
     * Keeps historical runs immutable while preventing retired definitions from being scheduled
     * again.
     */
    @Transactional
    public int deactivateByCodes(List<String> codes) {
        int changed = 0;
        for (String code : codes) {
            Optional<IngestionJobEntity> job = ingestionJobs.findByCodeIgnoreCase(code);
            if (job.isPresent() && job.get().isActive()) {
                job.get().setActive(false);
                ingestionJobs.save(job.get());
                changed++;
            }
        }
        return changed;
    }
}
