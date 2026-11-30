package com.hethongdata.taichinh.service.admin;

import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.*;
import com.hethongdata.taichinh.scheduler.SchedulerControls;
import com.hethongdata.taichinh.scheduler.SchedulerControls.Group;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AdminRuntimeService {
    private static final Logger LOG = LoggerFactory.getLogger(AdminRuntimeService.class);
    private final AdminConsoleReadService reads;
    private final AdminCommandService commands;
    private final SchedulerControls controls;

    public AdminRuntimeService(AdminConsoleReadService reads, AdminCommandService commands,
            SchedulerControls controls) {
        this.reads = reads;
        this.commands = commands;
        this.controls = controls;
    }

    public RuntimeStatus status() {
        var schedulers = new LinkedHashMap<String, SchedulerStatus>();
        try {
            var overrides = controls.overrides();
            for (var group : Group.values()) {
                schedulers.put(group.code(), new SchedulerStatus(
                        controls.enabled(group, overrides.get(group.code())), controls.intervalMs(group)));
            }
        } catch (DataAccessException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cannot read scheduler settings", error);
        }
        return new RuntimeStatus(reads.databaseUp() ? "UP" : "DOWN", Collections.unmodifiableMap(schedulers),
                "Asia/Ho_Chi_Minh", new WorkerStatus(commands.workerEnabled()));
    }

    public SchedulerStatus setScheduler(String name, boolean enabled, String actor) {
        var group = Arrays.stream(Group.values()).filter(candidate -> candidate.code().equals(name)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scheduler not found"));
        long intervalMs = controls.intervalMs(group);
        try {
            controls.setEnabled(group, enabled);
        } catch (DataAccessException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cannot save scheduler settings", error);
        }
        LOG.info("Scheduler setting updated: scheduler={}, enabled={}, actor={}", name, enabled, actor);
        return new SchedulerStatus(enabled, intervalMs);
    }
}
