package com.hethongdata.taichinh.service.validation;

import com.hethongdata.taichinh.service.admin.AdminConsoleReadService;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.RuleSummary;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.HistoryPage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.entity.validation.ValidationRuleEntity;
import com.hethongdata.taichinh.repository.jpa.validation.ValidationRuleJpaRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.ArrayList;

/** Lớp mồi (seed) danh mục quy tắc kiểm định (validation rules) ban đầu vào database, không thuộc luồng validate runtime chính. */
@Service
public class ValidationRuleCatalogService {
    private final ValidationRuleJpaRepository rules;
    private final ObjectMapper objectMapper;

    public ValidationRuleCatalogService(
            ValidationRuleJpaRepository rules, ObjectMapper objectMapper) {
        this.rules = rules;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public int seed() {
        List<Definition> all = definitions();
        all
                .forEach(
                        definition ->
                                rules.findByCode(definition.code)
                                        .ifPresentOrElse(
                                                existing ->
                                                        existing.refresh(
                                                                definition.name,
                                                                definition.domain,
                                                                definition.severity,
                                                                definition.type,
                                                                config(definition.config),
                                                                definition.description,
                                                                definition.executor),
                                                () ->
                                                        rules.save(
                                                                ValidationRuleEntity.create(
                                                                        definition.code,
                                                                        definition.name,
                                                                        definition.domain,
                                                                        definition.severity,
                                                                        definition.type,
                                                                        config(definition.config),
                                                                        definition.description,
                                                                        definition.executor))));
        return all.size();
    }

    public List<ValidationRuleEntity> list() {
        return rules.findAll();
    }

    @Transactional
    public ValidationRuleEntity update(
            Long ruleId,
            String name,
            String severity,
            String description,
            Boolean active,
            JsonNode ruleConfig) {
        ValidationRuleEntity entity = rules.findById(ruleId)
                .orElseThrow(() -> new IllegalArgumentException("Validation rule not found: " + ruleId));
        if (severity != null && !severity.isBlank()
                && !List.of("CRITICAL", "ERROR", "WARNING", "INFO").contains(severity.trim().toUpperCase())) {
            throw new IllegalArgumentException("Severity must be CRITICAL, ERROR, WARNING or INFO");
        }
        String normalizedSeverity = severity == null || severity.isBlank()
                ? null : severity.trim().toUpperCase();
        entity.updateRule(name, normalizedSeverity, description, active, ruleConfig);
        return rules.save(entity);
    }

    private JsonNode config(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Invalid built-in validation rule configuration", exception);
        }
    }

    private List<Definition> definitions() {
        List<Definition> all = new ArrayList<>(List.of(
                new Definition(
                        "PRICE_OHLC_VALID",
                        "OHLC price relationship",
                        "MARKET_PRICE",
                        "ERROR",
                        "BUSINESS",
                        "PRICE_OHLC_VALID",
                        "{\"fields\":[\"open\",\"high\",\"low\",\"close\"]}",
                        "Validates low <= open/close <= high."),
                new Definition(
                        "PRICE_NON_NEGATIVE",
                        "Non-negative market price",
                        "MARKET_PRICE",
                        "CRITICAL",
                        "RANGE",
                        "PRICE_NON_NEGATIVE",
                        "{\"minimum\":0}",
                        "Records an open validation result for a payload containing a negative price."),
                new Definition(
                        "MARKET_VOLUME_NON_NEGATIVE",
                        "Non-negative market volume",
                        "MARKET_PRICE",
                        "CRITICAL",
                        "RANGE",
                        "MARKET_VOLUME_NON_NEGATIVE",
                        "{\"minimum\":0}",
                        "Records an open validation result for a payload containing a negative trading volume."),
                new Definition(
                        "MARKET_PRICE_PAYLOAD_VALID",
                        "Valid quote or OHLCV market-price payload",
                        "MARKET_PRICE",
                        "CRITICAL",
                        "BUSINESS",
                        "MARKET_PRICE_PAYLOAD_VALID",
                        "{\"quoteInterval\":\"15m\",\"ohlcvInterval\":\"1d\"}",
                        "Validates symbol, timestamps, required close price, OHLC and non-negative volume/value."),
                new Definition(
                        "STATEMENT_REQUIRED_KEYS",
                        "Financial statement payload present",
                        "FINANCIAL_STATEMENT",
                        "ERROR",
                        "NOT_NULL",
                        "STATEMENT_REQUIRED_KEYS",
                        "{\"dataField\":\"data\"}",
                        "Rejects a financial statement response with no data rows."),
                new Definition(
                        "STATEMENT_ITEM_CODE_REQUIRED",
                        "Financial statement item code",
                        "FINANCIAL_STATEMENT",
                        "ERROR",
                        "NOT_NULL",
                        "STATEMENT_ITEM_CODE_REQUIRED",
                        "{\"field\":\"itemCode\"}",
                        "Each financial statement item must have itemCode."),
                new Definition(
                        "RAW_ENVELOPE_REQUIRED",
                        "Data response envelope",
                        "RAW",
                        "ERROR",
                        "FORMAT",
                        "RAW_ENVELOPE_REQUIRED",
                        "{\"required\":[\"provider\",\"dataset\",\"retrieved_at\",\"data\"]}",
                        "Applies only to data-bearing responses; link-only payloads are not rejected by this rule."),
                new Definition(
                        "DATA_COUNT_MATCH",
                        "Raw response item count",
                        "RAW",
                        "WARNING",
                        "RECONCILIATION",
                        "DATA_COUNT_MATCH",
                        "{\"countField\":\"count\",\"dataField\":\"data\"}",
                        "When supplied, count must equal the number of data items."),
                new Definition(
                        "RAW_ERROR_MESSAGE",
                        "Upstream error payload",
                        "RAW",
                        "CRITICAL",
                        "CUSTOM",
                        "RAW_ERROR_MESSAGE",
                        "{\"markers\":[\"error\",\"errors\",\"failed\"]}",
                        "Records an open validation result for a transport-success payload that carries an upstream error marker.")));
        // NEWS/NEWS_DATA are managed in validation_rules; initialize new databases through SQL migration.
        all.addAll(marketIndexDefinitions());
        all.add(new Definition("MACRO_PAYLOAD_VALID","Vietnam macro contract","MACRO","CRITICAL","BUSINESS","MACRO_PAYLOAD_VALID","{\"schema\":\"macro_observations.v1\",\"country\":\"VNM\"}","Requires official-source evidence, native periods, units, counts and duplicate-free observations."));
        return List.copyOf(all);
    }

    private List<Definition> marketIndexDefinitions() {
        return List.of(
                new Definition(
                        "INDEX_OHLCV_PAYLOAD_VALID",
                        "Valid market-index OHLCV payload",
                        "MARKET_INDEX",
                        "CRITICAL",
                        "BUSINESS",
                        "INDEX_OHLCV_PAYLOAD_VALID",
                        "{\"interval\":\"1D\",\"zone\":\"Asia/Ho_Chi_Minh\"}",
                        "Requires non-empty, duplicate-free daily rows with valid timestamps, OHLC and non-negative volume/value."),
                new Definition(
                        "INDEX_MEMBERS_PAYLOAD_VALID",
                        "Valid market-index membership snapshot",
                        "MARKET_INDEX",
                        "CRITICAL",
                        "BUSINESS",
                        "INDEX_MEMBERS_PAYLOAD_VALID",
                        "{\"symbolAliases\":[\"symbol\",\"ticker\",\"code\",\"organ_code\",\"stock_code\",\"stockCode\"]}",
                        "Requires a non-empty snapshot with resolvable symbols and no conflicting duplicate weights."));
    }

    private record Definition(
            String code,
            String name,
            String domain,
            String severity,
            String type,
            String executor,
            String config,
            String description) {}

    public HistoryPage<RuleSummary> ruleHistory(
            int page, int size, Boolean active, String dataDomain, String severity,
            String search) {
        var pageable = HistoryPage.request(page, size, search);
        var records = rules.findRuleHistory(
                active, dataDomain.trim(), severity.trim(), search.trim(), pageable);
        return HistoryPage.from(records.map(row -> new RuleSummary(
                row.getId(), row.getCode(), row.getName(),
                row.getDataDomain(), row.getSeverity(), row.getRuleType(),
                AdminConsoleReadService.safe(row.getRuleConfig()), AdminConsoleReadService.cleanText(row.getDescription()), row.getIsActive(),
                row.getCreatedAt(), row.getUpdatedAt(), row.getExecutorKey())));
    }
}
