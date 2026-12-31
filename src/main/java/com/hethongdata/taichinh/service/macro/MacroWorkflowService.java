package com.hethongdata.taichinh.service.macro;

import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.IngestionExecutionResponse;
import com.hethongdata.taichinh.entity.ingestion.IngestionJobEntity;
import com.hethongdata.taichinh.service.ingestion.IngestionRunPersistenceService;
import com.hethongdata.taichinh.service.ingestion.IngestionService;
import com.hethongdata.taichinh.service.validation.*;

import org.springframework.stereotype.Service;

import java.util.Set;

/** Scheduler/manual entry uses the same adapter, raw validation and data-version lifecycle. */
@Service
public class MacroWorkflowService {
    public static final Set<String> JOBS =
            Set.of("MACRO_VN_WORLDBANK_QUARTERLY", "MACRO_VN_BIS_QUARTERLY");
    private final IngestionService ingestion;
    private final ValidationJobService validation;
    private final MacroWorkflowPersistenceService writes;
    private final IngestionRunPersistenceService runs;
    private final DataVersionLifecycleService lifecycle;

    public MacroWorkflowService(
            IngestionService ingestion,
            ValidationJobService validation,
            MacroWorkflowPersistenceService writes,
            IngestionRunPersistenceService runs,
            DataVersionLifecycleService lifecycle) {
        this.ingestion = ingestion;
        this.validation = validation;
        this.writes = writes;
        this.runs = runs;
        this.lifecycle = lifecycle;
    }

    public boolean supports(String jobCode) {
        return JOBS.contains(jobCode);
    }

    public IngestionExecutionResponse execute(IngestionJobEntity job, String triggerType) {
        if (!supports(job.getCode()))
            throw new IllegalArgumentException("Unsupported macro workflow");
        var fetched = ingestion.ingestJob(job, triggerType);
        var checked = validation.validate(fetched.rawPayloadId());
        if (checked.failed() > 0 || "REJECTED".equals(checked.status()))
            return new IngestionExecutionResponse(
                    fetched.runId(),
                    fetched.rawPayloadId(),
                    "REJECTED",
                    fetched.upstreamStatus(),
                    fetched.contentType(),
                    fetched.checksumSha256(),
                    fetched.duplicateChecksum());
        if (checked.dataVersionId() == null)
            return new IngestionExecutionResponse(
                    fetched.runId(),
                    fetched.rawPayloadId(),
                    "REJECTED",
                    fetched.upstreamStatus(),
                    fetched.contentType(),
                    fetched.checksumSha256(),
                    fetched.duplicateChecksum());
        var run = runs.startInternalBatch(job.getDataSource(), job, triggerType, "MACRO_BUILD");
        try {
            var counts = writes.build(checked.dataVersionId(), run);
            return new IngestionExecutionResponse(
                    run.getId(),
                    fetched.rawPayloadId(),
                    counts.get("inserted") + counts.get("updated") > 0 ? "SUCCESS" : "NO_CHANGE",
                    200,
                    "application/json",
                    fetched.checksumSha256(),
                    counts.get("inserted") + counts.get("updated") == 0);
        } catch (RuntimeException e) {
            var failure = runs.markBuildFailed(run, "MACRO_BUILD", checked.dataVersionId(), e);
            lifecycle.rejectBuildFailure(checked.dataVersionId(), "MACRO_BUILD", e);
            throw failure == null ? e : failure;
        }
    }
}
