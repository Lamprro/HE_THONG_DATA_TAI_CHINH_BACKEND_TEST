package com.hethongdata.taichinh.entity.llm;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "llm_prompt_templates")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PromptTemplateEntity {
    @Id
    private UUID id;
    @Column(name = "task_code")
    private String taskCode;
    private String version;
    @Column(name = "input_domain")
    private String inputDomain;
    private String description;
    @Column(name = "system_prompt")
    private String systemPrompt;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_schema")
    private JsonNode requestSchema;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_schema")
    private JsonNode responseSchema;
    private String checksum;
    private boolean enabled;
    @Column(name = "created_at")
    private Instant createdAt;
}
