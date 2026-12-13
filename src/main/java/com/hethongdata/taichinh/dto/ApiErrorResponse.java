package com.hethongdata.taichinh.dto;

import java.time.Instant;
import java.util.UUID;

public record ApiErrorResponse(
        Instant timestamp,
        String category,
        UUID runId,
        Integer upstreamStatus,
        String message,
        String code,
        String field) {

    public ApiErrorResponse(Instant timestamp, String category, UUID runId, Integer upstreamStatus, String message) {
        this(timestamp, category, runId, upstreamStatus, message, category, null);
    }
}
