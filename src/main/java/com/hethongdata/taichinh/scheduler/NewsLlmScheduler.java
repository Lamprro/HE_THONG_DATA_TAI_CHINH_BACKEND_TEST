package com.hethongdata.taichinh.scheduler;

import com.hethongdata.taichinh.service.llm.LlmGateway;
import com.hethongdata.taichinh.service.llm.NewsLlmService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class NewsLlmScheduler {
    private static final Logger LOG=LoggerFactory.getLogger(NewsLlmScheduler.class);
    private final NewsLlmService service;
    private final LlmGateway gateway;
    private final SchedulerControls controls;

    public NewsLlmScheduler(NewsLlmService service, LlmGateway gateway, SchedulerControls controls) {
        this.service = service;
        this.gateway = gateway;
        this.controls = controls;
    }

    @Scheduled(fixedDelayString = SchedulerControls.LLM_DELAY)
    public void tick() {
        if (!controls.enabled(SchedulerControls.Group.LLM)) return;
        service.validatePending(5);
        if(!gateway.configured()) return;
        for(var article:service.candidates(5)) {
            try {service.executeAll(article);}
            catch(Exception e) {LOG.error("NEWS LLM processing failed for article {} ({})",article,e.getClass().getSimpleName());}
        }
    }
}
