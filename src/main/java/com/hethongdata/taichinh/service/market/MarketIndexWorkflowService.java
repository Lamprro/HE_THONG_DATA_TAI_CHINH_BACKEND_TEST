package com.hethongdata.taichinh.service.market;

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

/** Dispatches validated index batches to their matching internal build workflow. */
@Service
public class MarketIndexWorkflowService {
    public static final String PRICE_BUILD = "INDEX_PRICE_BUILD";
    public static final String MEMBERSHIP_BUILD = "INDEX_MEMBERSHIP_BUILD";
    private final DataVersionJpaRepository versions;
    private final RawPayloadJpaRepository rawPayloads;
    private final IngestionRunPersistenceService runs;
    private final MarketIndexWorkflowPersistenceService writes;
    private final DataVersionLifecycleService lifecycle;

    public MarketIndexWorkflowService(DataVersionJpaRepository versions,
            RawPayloadJpaRepository rawPayloads, IngestionRunPersistenceService runs,
            MarketIndexWorkflowPersistenceService writes,
            DataVersionLifecycleService lifecycle) {
        this.versions = versions;
        this.rawPayloads = rawPayloads;
        this.runs = runs;
        this.writes = writes;
        this.lifecycle = lifecycle;
    }

    public boolean supports(String jobCode) {
        return PRICE_BUILD.equals(jobCode) || MEMBERSHIP_BUILD.equals(jobCode);
    }

    public IngestionExecutionResponse execute(IngestionJobEntity job, String triggerType) {
        if (!supports(job.getCode())) throw new IllegalArgumentException("Unsupported index workflow");
        String workflow = job.getCode();
        String rawType = PRICE_BUILD.equals(workflow) ? "INDEX_OHLCV" : "INDEX_MEMBERS";
        List<DataVersionEntity> candidates = versions.findByDataDomainAndStatusOrderByCreatedAtAsc(
                "MARKET_INDEX", "ACTIVE").stream()
                .filter(version -> !rawPayloads.findByIngestionRunIdAndEntityTypeOrderByFetchedAtAsc(
                        version.getIngestionRunId(), rawType).isEmpty())
                .toList();
        return executeCandidates(job,triggerType,candidates);
    }

    public IngestionExecutionResponse executeVersion(IngestionJobEntity job,UUID id,String trigger) {
        if(!supports(job.getCode())) throw new IllegalArgumentException("Unsupported index builder");
        var version=DataVersionLifecycleService.requireActive(versions,id,"MARKET_INDEX");
        String rawType=PRICE_BUILD.equals(job.getCode())?"INDEX_OHLCV":"INDEX_MEMBERS";
        if(rawPayloads.findByIngestionRunIdAndEntityTypeOrderByFetchedAtAsc(version.getIngestionRunId(),rawType).isEmpty())
            throw new IllegalArgumentException("Selected version does not contain "+rawType);
        return executeCandidates(job,trigger,List.of(version));
    }

    private IngestionExecutionResponse executeCandidates(IngestionJobEntity job,String triggerType,List<DataVersionEntity> candidates) {
        String workflow=job.getCode();
        if (candidates.isEmpty()) {
            IngestionRunEntity run = runs.startInternalBatch(job.getDataSource(), job, triggerType, workflow);
            writes.noWork(run, workflow);
            return response(run.getId());
        }
        UUID lastRunId = null;
        int rejected = 0;
        IngestionExecutionException technicalFailure = null;
        for (DataVersionEntity version : candidates) {
            IngestionRunEntity run = runs.startInternalBatch(job.getDataSource(), job, triggerType, workflow);
            lastRunId = run.getId();
            try {
                if (PRICE_BUILD.equals(workflow)) writes.buildPrices(version.getId(), run);
                else writes.buildMemberships(version.getId(), run);
            } catch (RuntimeException exception) {
                IngestionExecutionException failure = runs.markBuildFailed(run, workflow, version.getId(), exception);
                if (failure != null) technicalFailure = failure;
                lifecycle.rejectBuildFailure(version.getId(), workflow, exception);
                rejected++;
            }
        }
        if (technicalFailure != null) throw technicalFailure;
        return response(lastRunId, rejected);
    }

    private IngestionExecutionResponse response(UUID runId) {
        return response(runId, 0);
    }

    private IngestionExecutionResponse response(UUID runId, int rejected) {
        return new IngestionExecutionResponse(runId, null,
                rejected == 0 ? "SUCCESS" : "COMPLETED_WITH_REJECTIONS", 200,
                "application/json", null, false);
    }
}
