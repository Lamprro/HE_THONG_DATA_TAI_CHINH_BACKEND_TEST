package com.hethongdata.taichinh.dto.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.time.Instant;
import java.util.UUID;
import lombok.Builder;

@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record CommandResponse(
        UUID id,
        UUID idempotencyKey,
        String action,
        String resourceKey,
        String reason,
        String principal,
        String status,
        JsonNode requestJson,
        JsonNode resultJson,
        JsonNode progressJson,
        UUID parentCommandId,
        String errorMessage,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        String acknowledgementNote) {}
