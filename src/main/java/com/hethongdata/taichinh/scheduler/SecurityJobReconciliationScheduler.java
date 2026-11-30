package com.hethongdata.taichinh.scheduler;

import com.hethongdata.taichinh.service.master.MasterDataService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Optional safety-net only; normal provisioning happens immediately when a security is made active.
 */
@Component
public class SecurityJobReconciliationScheduler {
    private static final Logger LOGGER =
            LoggerFactory.getLogger(SecurityJobReconciliationScheduler.class);
    private final MasterDataService masterDataService;
    private final SchedulerControls controls;

    public SecurityJobReconciliationScheduler(MasterDataService masterDataService, SchedulerControls controls) {
        this.masterDataService = masterDataService;
        this.controls = controls;
    }

    @Scheduled(fixedDelayString = SchedulerControls.RECONCILIATION_DELAY)
    public void reconcile() {
        if (!controls.enabled(SchedulerControls.Group.RECONCILIATION)) return;
        LOGGER.info(
                "Reconciled {} active-security job definitions",
                masterDataService.reconcileActiveSecurities());
    }
}
