package com.hethongdata.taichinh.service.market;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.IngestionExecutionResponse;
import com.hethongdata.taichinh.entity.ingestion.IngestionJobEntity;
import com.hethongdata.taichinh.service.ingestion.IngestionRunPersistenceService;
import com.hethongdata.taichinh.repository.jpa.validation.DataVersionJpaRepository;
import com.hethongdata.taichinh.service.validation.DataVersionLifecycleService;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class SupplementaryDataWorkflowService {
    private final DataVersionJpaRepository versions;private final IngestionRunPersistenceService runs;
    private final SupplementaryDataPersistenceService writes;private final DataVersionLifecycleService lifecycle;
    public SupplementaryDataWorkflowService(DataVersionJpaRepository versions,IngestionRunPersistenceService runs,
        SupplementaryDataPersistenceService writes,DataVersionLifecycleService lifecycle) {
        this.versions=versions;this.runs=runs;this.writes=writes;this.lifecycle=lifecycle;
    }
    public boolean supports(String code) {return Set.of("FOREIGN_TRADE_BUILD","SECURITY_REFERENCE_BUILD").contains(code);}
    public IngestionExecutionResponse execute(IngestionJobEntity job,String trigger) {
        String domain="FOREIGN_TRADE_BUILD".equals(job.getCode())?"MARKET_FOREIGN":"SECURITY_REFERENCE";
        var candidates=versions.findByDataDomainAndStatusOrderByCreatedAtAsc(domain,"ACTIVE");
        return executeCandidates(job,trigger,domain,candidates);
    }
    public IngestionExecutionResponse executeVersion(IngestionJobEntity job,UUID id,String trigger) {
        if(!supports(job.getCode())) throw new IllegalArgumentException("Unsupported supplementary builder");
        String domain="FOREIGN_TRADE_BUILD".equals(job.getCode())?"MARKET_FOREIGN":"SECURITY_REFERENCE";
        return executeCandidates(job,trigger,domain,List.of(DataVersionLifecycleService.requireActive(versions,id,domain)));
    }
    private IngestionExecutionResponse executeCandidates(IngestionJobEntity job,String trigger,String domain,List<com.hethongdata.taichinh.entity.validation.DataVersionEntity> candidates) {
        UUID last=null;int rejected=0;
        com.hethongdata.taichinh.service.ingestion.IngestionExecutionException technicalFailure=null;
        if(candidates.isEmpty()) {var run=runs.startInternalBatch(job.getDataSource(),job,trigger,job.getCode());writes.noWork(run);last=run.getId();}
        for(var version:candidates) {
            var run=runs.startInternalBatch(job.getDataSource(),job,trigger,job.getCode());last=run.getId();
            try {writes.build(version.getId(),domain,run);}
            catch(RuntimeException e) {var failure=runs.markBuildFailed(run,job.getCode(),version.getId(),e);if(failure!=null) technicalFailure=failure;lifecycle.rejectBuildFailure(version.getId(),job.getCode(),e);rejected++;}
        }
        if(technicalFailure!=null) throw technicalFailure;
        return new IngestionExecutionResponse(last,null,rejected==0?"SUCCESS":"COMPLETED_WITH_REJECTIONS",200,"application/json",null,false);
    }
}
