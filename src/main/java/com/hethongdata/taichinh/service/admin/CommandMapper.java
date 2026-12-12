package com.hethongdata.taichinh.service.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.dto.admin.CommandResponse;
import com.hethongdata.taichinh.entity.admin.AdminCommandEntity;

final class CommandMapper {
    private CommandMapper() {}

    static CommandResponse toResponse(AdminCommandEntity row, ObjectMapper json) {
        return CommandResponse.builder()
                .id(row.getId())
                .idempotencyKey(row.getIdempotencyKey())
                .action(row.getAction())
                .resourceKey(row.getResourceKey())
                .reason(row.getReason())
                .principal(row.getPrincipal())
                .status(row.getStatus())
                .requestJson(safeJson(row.getRequestJson(), json))
                .resultJson(safeJson(row.getResultJson(), json))
                .progressJson(safeJson(row.getProgressJson(), json))
                .parentCommandId(row.getParentCommandId())
                .errorMessage(row.getErrorMessage())
                .createdAt(row.getCreatedAt())
                .startedAt(row.getStartedAt())
                .finishedAt(row.getFinishedAt())
                .acknowledgementNote(row.getAcknowledgementNote())
                .build();
    }

    private static JsonNode safeJson(String text, ObjectMapper json) {
        if (text == null) return null;
        try {
            return AdminConsoleReadService.safe(json.readTree(text));
        } catch (JsonProcessingException ignored) {
            return json.getNodeFactory().textNode("Invalid stored JSON");
        }
    }
}
