package com.hethongdata.taichinh.scheduler;

import com.hethongdata.taichinh.dto.news.NewsRecoveryDtos.ExecuteRequest;
import com.hethongdata.taichinh.service.news.recovery.*;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Opt-in worker; recovers URL-only sources, never auto-approves a proposal. */
@Component
public class NewsRecoveryScheduler {
  private final NewsRecoveryStore store;
  private final NewsRecoveryService service;
  private final SchedulerControls controls;

  public NewsRecoveryScheduler(NewsRecoveryStore store, NewsRecoveryService service, SchedulerControls controls) {
    this.store = store;
    this.service = service;
    this.controls = controls;
  }

  @Scheduled(fixedDelayString = SchedulerControls.RECOVERY_DELAY)
  public void tick() {
    if (!controls.enabled(SchedulerControls.Group.RECOVERY)) return;
    if (!service.configuration().llmConfigured()) return;
    for (var candidate : store.candidates(1))
      try {
        service.execute(candidate.articleId(), new ExecuteRequest(List.of()));
      } catch (Exception error) {
        LoggerFactory.getLogger(getClass())
            .warn(
                "News recovery failed for {} ({})",
                candidate.articleId(),
                error.getClass().getSimpleName());
      }
  }
}
