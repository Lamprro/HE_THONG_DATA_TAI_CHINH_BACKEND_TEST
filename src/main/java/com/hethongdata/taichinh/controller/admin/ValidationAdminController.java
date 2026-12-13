package com.hethongdata.taichinh.controller.admin;

import com.hethongdata.taichinh.service.admin.AdminConsoleReadService;
import com.hethongdata.taichinh.dto.validation.ValidationDtos.RuleUpdateRequest;
import com.hethongdata.taichinh.dto.validation.ValidationDtos.SourceReview;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.RuleSummary;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.VersionSummary;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.ResultSummary;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.HistoryPage;
import com.hethongdata.taichinh.dto.validation.ValidationDtos.ValidationExecutionResponse;
import com.hethongdata.taichinh.dto.validation.ValidationDtos.DataVersionResponse;
import com.hethongdata.taichinh.dto.validation.ValidationDtos.ValidationResultResponse;
import com.hethongdata.taichinh.dto.validation.ValidationDtos.ValidationRuleResponse;
import com.hethongdata.taichinh.service.validation.ValidationJobService;
import com.hethongdata.taichinh.service.validation.DataVersionLifecycleService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RequestBody;
import com.hethongdata.taichinh.service.validation.ValidationRuleCatalogService;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/validation")
public class ValidationAdminController {
    private final ValidationJobService jobs;
    private final ValidationRuleCatalogService rules;
    private final DataVersionLifecycleService lifecycle;
    private final AdminConsoleReadService admin;

    public ValidationAdminController(ValidationJobService jobs, ValidationRuleCatalogService rules,
            DataVersionLifecycleService lifecycle, AdminConsoleReadService admin) {
        this.jobs = jobs;
        this.rules = rules;
        this.lifecycle = lifecycle;
        this.admin = admin;
    }

    @PostMapping("/rules/seed")
    public Map<String, Integer> seedRules() {
        return Map.of("seeded", rules.seed());
    }

    @GetMapping("/rules")
    public List<ValidationRuleResponse> listRules() {
        return rules.list().stream().map(ValidationRuleResponse::from).toList();
    }

    @PatchMapping("/rules/{ruleId}")
    public ValidationRuleResponse updateRule(
            @PathVariable Long ruleId, @RequestBody RuleUpdateRequest request) {
        return ValidationRuleResponse.from(rules.update(
                ruleId,
                request.name(),
                request.severity(),
                request.description(),
                request.active(),
                request.ruleConfig()));
    }

    @PostMapping("/raw-payloads/{rawPayloadId}")
    public ValidationExecutionResponse validateRaw(@PathVariable UUID rawPayloadId) {
        return jobs.validate(rawPayloadId);
    }

    @PostMapping("/pending")
    public List<ValidationExecutionResponse> validatePending(
            @RequestParam(defaultValue = "50") int limit) {
        return jobs.validatePending(limit);
    }

    @GetMapping("/results")
    public List<ValidationResultResponse> results(@RequestParam(defaultValue = "50") int limit) {
        return jobs.latestResults(limit, false);
    }

    @GetMapping("/results/open")
    public List<ValidationResultResponse> openFailures(
            @RequestParam(defaultValue = "50") int limit) {
        return jobs.latestResults(limit, true);
    }

    @PostMapping("/data-versions/{versionId}/review")
    public DataVersionResponse review(@PathVariable UUID versionId, @Valid @RequestBody SourceReview decision,
            Authentication authentication) {
        UUID userId = admin.requireAdminUserId(authentication.getName());
        return DataVersionResponse.from(lifecycle.reviewSourceConflict(versionId, userId, decision.accept(), decision.reason()));
    }

    @GetMapping("/data-versions")
    public List<DataVersionResponse> versions(@RequestParam(defaultValue = "50") int limit) {
        return lifecycle.latestVersions(limit);
    }

    @GetMapping("/results/history")
    public HistoryPage<ResultSummary> resultHistory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) UUID runId,
            @RequestParam(required = false) UUID rawPayloadId,
            @RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "") String validationTarget,
            @RequestParam(defaultValue = "") String severity,
            @RequestParam(defaultValue = "") String handlingStatus,
            @RequestParam(defaultValue = "") String search) {
        return jobs.resultHistory(page, size, runId, rawPayloadId, status, validationTarget, severity, handlingStatus, search);
    }

    @GetMapping("/data-versions/history")
    public HistoryPage<VersionSummary> versionHistory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) UUID id,
            @RequestParam(required = false) UUID runId,
            @RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "") String dataDomain,
            @RequestParam(defaultValue = "") String search) {
        return lifecycle.versionHistory(page, size, id, runId, status, dataDomain, search);
    }

    @GetMapping("/rules/history")
    public HistoryPage<RuleSummary> ruleHistory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "") String dataDomain,
            @RequestParam(defaultValue = "") String severity,
            @RequestParam(defaultValue = "") String search) {
        return rules.ruleHistory(page, size, active, dataDomain, severity, search);
    }
}
