package com.hethongdata.taichinh.service.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hethongdata.taichinh.repository.jpa.LocalAiPublicationRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalAiPublicationContractTests {
    private final ObjectMapper json = new ObjectMapper();
    private final LocalAiPublicationRepository records = mock(LocalAiPublicationRepository.class);
    private final LocalAiPublicationService service = new LocalAiPublicationService(records, null, json);

    private ObjectNode snapshot() {
        var root = json.createObjectNode().put("schema", "local_ai.suite.batch.output.v1")
                .put("execution_mode", "FROZEN_SNAPSHOT_RESEARCH").put("cutoff", "2026-09-30")
                .put("issued_at", "2026-10-23T00:00:00Z").put("issued_after_origin", true)
                .put("production_eligible", false).put("replace_llm", false);
        var predictions = root.putArray("results").addObject().put("ticker", "VNM").putObject("predictions");
        model(predictions, "direction_h1", 1, "2026Q4").put("score_up", 0.56).put("threshold", 0.5).put("direction", "UP");
        model(predictions, "direction_h4", 4, "2027Q3").put("score_up", 0.0).put("threshold", 0.5).put("direction", "NOT_UP");
        model(predictions, "quantile_h1", 1, "2026Q4").put("return_unit", "FRACTION")
                .put("return_p10", -0.1).put("return_p50", 0.0).put("return_p90", 0.1);
        return root;
    }

    private ObjectNode model(ObjectNode predictions, String task, int horizon, String period) {
        return predictions.putObject(task).put("schema", "local_ai.suite." + task + ".v1.output")
                .put("task", task).put("ticker", "VNM").put("cutoff", "2026-09-30")
                .put("horizon_quarters", horizon).put("target_period", period)
                .put("production_eligible", false).put("replace_llm", false);
    }

    private ObjectNode prediction(ObjectNode source, String task) {
        return (ObjectNode) source.path("results").path(0).path("predictions").path(task);
    }

    private void rejects(ObjectNode source) {
        assertThatThrownBy(() -> service.show(UUID.randomUUID(), "first", "VNM", source, "admin"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(422));
        verifyNoInteractions(records);
    }

    @Test void validSnapshotPreservesPublicShapeAndQuarterRollover() {
        var source = snapshot();
        var view = service.project("VNM", source);
        assertThat(view.path("research").asBoolean()).isTrue();
        assertThat(view.path("metrics").size()).isEqualTo(3);
        assertThat(view.path("metrics").path(1).path("period").asText()).isEqualTo("2027Q3");
        assertThat(view.toString()).doesNotContain("threshold", "production_eligible", "replace_llm");
        var id = UUID.randomUUID();
        service.show(id, "first", "VNM", source, "admin");
        verify(records).show(eq(id), eq("first"), eq(java.time.LocalDate.parse("2026-09-30")), eq(view.toString()), eq("admin"));
    }

    @Test void rejectsScoreRangeAndDirectionMismatch() {
        for (double score : new double[]{-0.01, 1.01, 0.2}) {
            var source = snapshot();
            prediction(source, "direction_h1").put("score_up", score);
            rejects(source);
        }
        var threshold = snapshot(); prediction(threshold, "direction_h1").put("threshold", 1.1); rejects(threshold);
    }

    @Test void rejectsCrossedQuantiles() {
        var source = snapshot(); prediction(source, "quantile_h1").put("return_p50", 0.2); rejects(source);
        source = snapshot(); prediction(source, "quantile_h1").put("return_p10", 0.05); rejects(source);
    }

    @Test void rejectsMismatchedMetadataAndIssueDate() {
        var source = snapshot(); prediction(source, "direction_h4").put("target_period", "2027Q4"); rejects(source);
        source = snapshot(); prediction(source, "direction_h4").put("horizon_quarters", 1); rejects(source);
        source = snapshot(); prediction(source, "direction_h1").put("schema", "other"); rejects(source);
        source = snapshot(); prediction(source, "direction_h1").put("task", "direction_h2"); rejects(source);
        source = snapshot(); prediction(source, "direction_h1").put("cutoff", "2026-06-30"); rejects(source);
        source = snapshot(); source.put("issued_at", "2026-09-29T00:00:00Z"); rejects(source);
        source = snapshot(); source.put("production_eligible", true); rejects(source);
        source = snapshot(); prediction(source, "direction_h1").put("replace_llm", true); rejects(source);
    }
}
