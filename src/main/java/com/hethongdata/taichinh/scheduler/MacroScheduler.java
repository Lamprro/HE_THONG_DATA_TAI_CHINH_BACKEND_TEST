package com.hethongdata.taichinh.scheduler;

import com.hethongdata.taichinh.service.ingestion.IngestionJobService;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Macro-only polling uses the existing job cron/retry policy without enabling unrelated jobs. */
@Component
public class MacroScheduler {
    private final IngestionJobService jobs;
    private final SchedulerControls controls;

    public MacroScheduler(IngestionJobService jobs, SchedulerControls controls) {
        this.jobs = jobs;
        this.controls = controls;
    }

    @Scheduled(fixedDelayString = SchedulerControls.MACRO_DELAY)
    public void poll() {
        if (!controls.enabled(SchedulerControls.Group.MACRO)) return;
        jobs.executeDueMacroJobs();
    }
}
