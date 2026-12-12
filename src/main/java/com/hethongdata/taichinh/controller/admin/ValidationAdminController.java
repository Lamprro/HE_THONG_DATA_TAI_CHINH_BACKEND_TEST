package com.hethongdata.taichinh.controller.admin;

import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.RuleSummary;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.VersionSummary;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.ResultSummary;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.HistoryPage;
import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.dto.validation.ValidationExecutionResponse;
import com.hethongdata.taichinh.entity.validation.DataVersionEntity;
import com.hethongdata.taichinh.entity.validation.ValidationResultEntity;
import com.hethongdata.taichinh.entity.validation.ValidationRuleEntity;
import com.hethongdata.taichinh.repository.jpa.validation.DataVersionJpaRepository;
import com.hethongdata.taichinh.repository.jpa.validation.ValidationResultJpaRepository;
import com.hethongdata.taichinh.service.validation.ValidationJobService;
import com.hethongdata.taichinh.service.validation.DataVersionLifecycleService;
import com.hethongdata.taichinh.repository.jpa.account.AccountJpaRepository;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import com.hethongdata.taichinh.service.validation.ValidationRuleCatalogService;

import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/validation")
public class ValidationAdminController {
    private final ValidationJobService jobs;
    private final ValidationRuleCatalogService rules;
    private final ValidationResultJpaRepository results;
    private final DataVersionJpaRepository versions;
    private final DataVersionLifecycleService lifecycle;
    private final AccountJpaRepository accounts;

    public record SourceReview(@NotNull Boolean accept, String reason) {}

    public record RuleUpdateRequest(
            String name,
            String severity,
            String description,
            Boolean active,
            JsonNode ruleConfig) {}

    public ValidationAdminController(
            ValidationJobService jobs,
            ValidationRuleCatalogService rules,
            ValidationResultJpaRepository results,
            DataVersionJpaRepository versions, DataVersionLifecycleService lifecycle, AccountJpaRepository accounts) {
        this.jobs = jobs;
        this.rules = rules;
        this.results = results;
        this.versions = versions;
        this.lifecycle = lifecycle;
        this.accounts = accounts;
    }

    @PostMapping("/rules/seed")
    public Map<String, Integer> seedRules() {
        return Map.of("seeded", rules.seed());
    }

    @GetMapping("/rules")
    public List<ValidationRuleEntity> listRules() {
        return rules.list();
    }

    @PatchMapping("/rules/{ruleId}")
    public ValidationRuleEntity updateRule(
            @PathVariable Long ruleId, @RequestBody RuleUpdateRequest request) {
        return rules.update(
                ruleId,
                request.name(),
                request.severity(),
                request.description(),
                request.active(),
                request.ruleConfig());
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
    public List<ValidationResultEntity> results(@RequestParam(defaultValue = "50") int limit) {
        return results.findAllByOrderByCheckedAtDesc(
                PageRequest.of(0, Math.max(1, Math.min(limit, 100))));
    }

    @GetMapping("/results/open")
    public List<ValidationResultEntity> openFailures(
            @RequestParam(defaultValue = "50") int limit) {
        return results.findByStatusAndHandlingStatusOrderByCheckedAtDesc(
                "FAIL", "OPEN", PageRequest.of(0, Math.max(1, Math.min(limit, 100))));
    }

    @PostMapping("/data-versions/{versionId}/review")
    public DataVersionEntity review(@PathVariable UUID versionId, @Valid @RequestBody SourceReview decision,
            Authentication authentication) {
        var matches = accounts.findTop2ByUsername(authentication.getName());
        if (matches.size() != 1 || matches.getFirst().getUserId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin account has no unique user profile");
        }
        return lifecycle.reviewSourceConflict(versionId, matches.getFirst().getUserId(), decision.accept(), decision.reason());
    }

    @GetMapping("/data-versions")
    public List<DataVersionEntity> versions(@RequestParam(defaultValue = "50") int limit) {
        return versions.findAllByOrderByCreatedAtDesc(
                PageRequest.of(0, Math.max(1, Math.min(limit, 100))));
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
