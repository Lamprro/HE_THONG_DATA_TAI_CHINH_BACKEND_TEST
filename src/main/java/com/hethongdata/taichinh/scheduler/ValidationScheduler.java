package com.hethongdata.taichinh.scheduler;

import com.hethongdata.taichinh.service.validation.ValidationJobService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Triggers validation of pending raw payloads when the validation scheduler is enabled. */
@Component
public class ValidationScheduler {
    private static final Logger LOGGER = LoggerFactory.getLogger(ValidationScheduler.class);
    private final ValidationJobService jobs;
    private final SchedulerControls controls;

    public ValidationScheduler(ValidationJobService jobs, SchedulerControls controls) {
        this.jobs = jobs;
        this.controls = controls;
    }

    @Scheduled(fixedDelayString = SchedulerControls.VALIDATION_DELAY)
    public void validatePendingRawPayloads() {
        if (!controls.enabled(SchedulerControls.Group.VALIDATION)) return;
        LOGGER.debug("Validation scheduler triggered: polling for pending raw payloads");
        var results = jobs.validatePending(50);
        if (!results.isEmpty()) {
            LOGGER.info("Validation scheduler processed {} pending payloads in this cycle", results.size());
        }
    }
}
