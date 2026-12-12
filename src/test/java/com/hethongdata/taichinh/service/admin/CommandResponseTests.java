package com.hethongdata.taichinh.service.admin;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.entity.admin.AdminCommandEntity;
import com.hethongdata.taichinh.repository.jpa.admin.AdminCommandJpaRepository;
import java.util.HashSet;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

class CommandResponseTests {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final AdminCommandEntity row = mock(AdminCommandEntity.class);

    private final AdminCommandJpaRepository repo = mock(AdminCommandJpaRepository.class);
    private final AdminCommandService service = new AdminCommandService(repo, json, null, null, null, null,
            mock(PlatformTransactionManager.class), null, null, mock(AdminCommandEvents.class));

    @AfterEach void stopWorker() {
        service.stop();
    }

    @Test void preservesWireContractAndMasksOnlyTheResponse() {
        when(row.getRequestJson()).thenReturn("""
                {"count":12,"apiKey":"example"}
                """);
        when(row.getResultJson()).thenReturn("bad json");
        when(row.getProgressJson()).thenReturn(null);
        when(row.getStatus()).thenReturn("FAILED");
        when(row.getReason()).thenReturn("review");
        when(row.getPrincipal()).thenReturn("operator");
        var id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(row));
        var body = json.valueToTree(service.find(id));
        var keys = new HashSet<String>();
        body.fieldNames().forEachRemaining(keys::add);
        assertThat(keys).containsExactlyInAnyOrder("id", "idempotency_key", "action", "resource_key",
                "reason", "principal", "status", "request_json", "result_json", "progress_json",
                "parent_command_id", "error_message", "created_at", "started_at", "finished_at",
                "acknowledgement_note");
        assertThat(body.at("/request_json/apiKey").asText()).isEqualTo("[redacted]");
        assertThat(body.at("/request_json/count").isTextual()).isTrue();
        assertThat(body.get("progress_json").isNull()).isTrue();
        assertThat(body.get("result_json").asText()).isEqualTo("Invalid stored JSON");
        assertThat(body.get("status").asText()).isEqualTo("FAILED");
        assertThat(body.get("principal").asText()).isEqualTo("operator");
        assertThat(body.get("reason").asText()).isEqualTo("review");
    }

    @Test void retryUsesStoredNumbersAndResumesOnlyFromSavedSource() throws Exception {
        var id = UUID.randomUUID();
        var run = UUID.randomUUID();
        var job = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.of(row));
        when(repo.findById(argThat(other -> other != null && !other.equals(id)))).thenReturn(Optional.of(row));
        when(repo.insertQueued(any(), any(), any(), any(), any(), any(), any(), eq(id), any())).thenReturn(1);
        when(row.getStatus()).thenReturn("FAILED");
        when(row.getAction()).thenReturn("RUN_JOB");
        when(row.getRequestJson()).thenReturn(json.createObjectNode().put("jobId", job.toString())
                .put("count", 42).toString());
        service.retry(id, UUID.randomUUID(), "reviewed", true);
        var payload = ArgumentCaptor.forClass(String.class);
        verify(repo).insertQueued(any(), any(), any(), eq("RUN_JOB"), any(), any(), payload.capture(), eq(id), any());
        assertThat(json.readTree(payload.getValue()).path("count").isInt()).isTrue();

        when(row.getAction()).thenReturn("INGEST_VALIDATE_BUILD");
        when(row.getProgressJson()).thenReturn(json.createObjectNode().put("sourceRunId", run.toString()).toString());
        service.retry(id, UUID.randomUUID(), "resume", true);
        verify(repo).insertQueued(any(), any(), any(), eq("PROCESS_RUN"), any(), any(),
                eq(json.createObjectNode().put("runId", run.toString()).toString()), eq(id), any());

        when(row.getProgressJson()).thenReturn("bad json");
        assertThatThrownBy(() -> service.retry(id, UUID.randomUUID(), "resume", true))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        verify(repo, times(2)).insertQueued(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }
}
