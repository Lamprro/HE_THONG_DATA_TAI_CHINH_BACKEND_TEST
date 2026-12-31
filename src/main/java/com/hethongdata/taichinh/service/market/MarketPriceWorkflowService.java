package com.hethongdata.taichinh.service.market;

import com.hethongdata.taichinh.application.port.error.ExternalErrorCategory;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.IngestionExecutionResponse;
import com.hethongdata.taichinh.entity.ingestion.IngestionJobEntity;
import com.hethongdata.taichinh.entity.ingestion.IngestionRunEntity;
import com.hethongdata.taichinh.entity.validation.DataVersionEntity;
import com.hethongdata.taichinh.service.ingestion.IngestionExecutionException;
import com.hethongdata.taichinh.service.ingestion.IngestionRunPersistenceService;
import com.hethongdata.taichinh.repository.jpa.ingestion.RawPayloadJpaRepository;
import com.hethongdata.taichinh.repository.jpa.validation.DataVersionJpaRepository;
import com.hethongdata.taichinh.service.validation.DataVersionLifecycleService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** Consumes accepted market-price versions and materializes canonical price rows. */
@Service
public class MarketPriceWorkflowService {
    public static final String WORKFLOW = "MARKET_PRICE_BUILD";
    private final DataVersionJpaRepository versions;
    private final RawPayloadJpaRepository rawPayloads;
    private final IngestionRunPersistenceService runs;
    private final MarketPriceWorkflowPersistenceService writes;
    private final DataVersionLifecycleService lifecycle;

    public MarketPriceWorkflowService(DataVersionJpaRepository versions,
            RawPayloadJpaRepository rawPayloads, IngestionRunPersistenceService runs,
            MarketPriceWorkflowPersistenceService writes,
            DataVersionLifecycleService lifecycle) {
        this.versions = versions;
        this.rawPayloads = rawPayloads;
        this.runs = runs;
        this.writes = writes;
        this.lifecycle = lifecycle;
    }

    public boolean supports(String code) { return WORKFLOW.equals(code); }

    public IngestionExecutionResponse execute(IngestionJobEntity job, String triggerType) {
        if (!supports(job.getCode())) throw new IllegalArgumentException("Unsupported market price workflow");
        List<DataVersionEntity> candidates = versions.findByDataDomainAndStatusOrderByCreatedAtAsc(
                "MARKET_PRICE", "ACTIVE").stream().filter(this::containsPricePayload).toList();
        return executeCandidates(job, triggerType, candidates);
    }

    /** Operate on an explicitly reviewed version without consuming other operators' backlog. */
    public IngestionExecutionResponse executeVersion(IngestionJobEntity job, UUID versionId, String triggerType) {
        if (!supports(job.getCode())) throw new IllegalArgumentException("Requires MARKET_PRICE_BUILD job");
        var version = DataVersionLifecycleService.requireActive(versions, versionId, "MARKET_PRICE");
        if (!containsPricePayload(version))
            throw new IllegalArgumentException("Requires an ACTIVE market-price version with QUOTE/OHLCV source payloads");
        return executeCandidates(job, triggerType, List.of(version));
    }

    private IngestionExecutionResponse executeCandidates(IngestionJobEntity job, String triggerType, List<DataVersionEntity> candidates) {
        if (candidates.isEmpty()) {
            IngestionRunEntity run = runs.startInternalBatch(job.getDataSource(), job, triggerType, WORKFLOW);
            writes.noWork(run);
            return response(run.getId());
        }
        UUID lastRunId = null;
        int rejected = 0;
        boolean pendingReview = false;
        IngestionExecutionException technicalFailure = null;
        for (DataVersionEntity version : candidates) {
            IngestionRunEntity run = runs.startInternalBatch(job.getDataSource(), job, triggerType, WORKFLOW);
            lastRunId = run.getId();
            try {
                writes.build(version.getId(), run);
            } catch (DataVersionLifecycleService.SourceConflict conflict) {
                lifecycle.holdConflict(version.getId(), conflict);
                runs.markFailed(run, ExternalErrorCategory.PROTOCOL.name(), null,
                        WORKFLOW + " waiting for source review: " + version.getId());
                pendingReview = true;
            } catch (RuntimeException exception) {
                IngestionExecutionException failure = runs.markBuildFailed(run, WORKFLOW, version.getId(), exception);
                if (failure != null) technicalFailure = failure;
                lifecycle.rejectBuildFailure(version.getId(), WORKFLOW, exception);
                rejected++;
            }
        }
        if (technicalFailure != null) throw technicalFailure;
        return response(lastRunId, rejected, pendingReview);
    }

    private boolean containsPricePayload(DataVersionEntity version) {
        return rawPayloads.findByIngestionRunIdOrderByFetchedAtDesc(version.getIngestionRunId())
                .stream().anyMatch(raw -> "QUOTE".equalsIgnoreCase(raw.getEntityType())
                        || "OHLCV".equalsIgnoreCase(raw.getEntityType()));
    }

    private IngestionExecutionResponse response(UUID runId) {
        return response(runId, 0, false);
    }

    private IngestionExecutionResponse response(UUID runId, int rejected, boolean pendingReview) {
        return new IngestionExecutionResponse(runId, null,
                pendingReview ? "PENDING_REVIEW" : rejected == 0 ? "SUCCESS" : "COMPLETED_WITH_REJECTIONS", 200,
                "application/json", null, false);
    }
}
