package com.hethongdata.taichinh.scheduler;

import com.hethongdata.taichinh.service.ingestion.IngestionJobService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls for due ingestion jobs. Job definitions and execution rules belong to the ingestion
 * services.
 */
@Component
public class IngestionJobScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(IngestionJobScheduler.class);
    private final IngestionJobService ingestionJobService;
    private final SchedulerControls controls;

    public IngestionJobScheduler(IngestionJobService ingestionJobService, SchedulerControls controls) {
        this.ingestionJobService = ingestionJobService;
        this.controls = controls;
    }

    @Scheduled(fixedDelayString = SchedulerControls.INGESTION_DELAY)
    public void poll() {
        if (!controls.enabled(SchedulerControls.Group.INGESTION)) return;
        LOGGER.debug("Ingestion job scheduler triggered: polling for due jobs");
        ingestionJobService.executeDueJobs();
    }
}
