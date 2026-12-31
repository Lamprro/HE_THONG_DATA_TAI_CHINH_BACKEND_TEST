package com.hethongdata.taichinh.entity.validation;

import com.fasterxml.jackson.databind.JsonNode;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "validation_rules")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ValidationRuleEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "code")
    private String code;

    @Column(name = "name")
    private String name;

    @Column(name = "data_domain")
    private String dataDomain;

    @Column(name = "severity")
    private String severity;

    @Column(name = "rule_type")
    private String ruleType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rule_config")
    private JsonNode ruleConfig;

    @Column(name = "description")
    private String description;

    @Column(name = "is_active")
    private Boolean isActive;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "executor_key")
    private String executorKey;

    /** Same shape as the rule snapshots of LLM results; the rule version is config.version. */
    public JsonNode snapshot() {
        var snapshot = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                .put("id", id).put("code", code).put("executor", executorKey).put("severity", severity);
        snapshot.set("config", ruleConfig == null ? null : ruleConfig.deepCopy());
        return snapshot;
    }

    public static ValidationRuleEntity create(
            String code,
            String name,
            String dataDomain,
            String severity,
            String ruleType,
            JsonNode ruleConfig,
            String description,
            String executorKey) {
        ValidationRuleEntity entity = new ValidationRuleEntity();
        entity.code = code;
        entity.name = name;
        entity.dataDomain = dataDomain;
        entity.severity = severity;
        entity.ruleType = ruleType;
        entity.ruleConfig = ruleConfig;
        entity.description = description;
        entity.executorKey = executorKey;
        entity.isActive = true;
        entity.createdAt = Instant.now();
        entity.updatedAt = entity.createdAt;
        return entity;
    }

    public void refresh(
            String name,
            String dataDomain,
            String severity,
            String ruleType,
            JsonNode ruleConfig,
            String description,
            String executorKey) {
        this.name = name;
        this.dataDomain = dataDomain;
        this.severity = severity;
        this.ruleType = ruleType;
        this.ruleConfig = ruleConfig;
        this.description = description;
        this.executorKey = executorKey;
        this.isActive = true;
        this.updatedAt = Instant.now();
    }

    public void updateRule(
            String name,
            String severity,
            String description,
            Boolean isActive,
            JsonNode ruleConfig) {
        if (name != null && !name.isBlank()) this.name = name.trim();
        if (severity != null && !severity.isBlank()) this.severity = severity.trim();
        if (description != null) this.description = description.trim();
        if (isActive != null) this.isActive = isActive;
        if (ruleConfig != null) this.ruleConfig = ruleConfig;
        this.updatedAt = Instant.now();
    }
}
