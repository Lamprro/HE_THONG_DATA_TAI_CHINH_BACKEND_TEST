package com.hethongdata.taichinh.controller.admin;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.Operation;
import com.hethongdata.taichinh.service.admin.AdminChangeLog;
import com.hethongdata.taichinh.service.user.LocalAiPublicationService;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import org.junit.jupiter.api.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/** The trainer's refusal reason reaches the administrator; its internals do not. */
class LocalAiRefusalTests {
    private static final String TOKEN = "fixture-service-credential";
    private final Principal operator = () -> "operator";
    private HttpServer server;
    private LocalAiAdminController controller;
    private volatile int status;
    private volatile String body;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        controller = new LocalAiAdminController(RestClient.builder(),
                "http://127.0.0.1:" + server.getAddress().getPort(), TOKEN,
                mock(LocalAiPublicationService.class), mock(AdminChangeLog.class));
    }

    @AfterEach
    void stop() { server.stop(0); }

    private ResponseStatusException refused(int upstream, String response) {
        status = upstream;
        body = response;
        return catchThrowableOfType(ResponseStatusException.class,
                () -> controller.marketAction("suite-v2", "publish", new Operation("Reviewed package"), operator));
    }

    @Test
    void refusalReasonIsShown() {
        var insufficient = refused(400, "{\"detail\":\"INSUFFICIENT_FINAL_TRAIN_ROWS: 40 < 252\"}");
        assertThat(insufficient.getStatusCode().value()).isEqualTo(400);
        assertThat(insufficient.getReason()).isEqualTo("Invalid Local AI request: INSUFFICIENT_FINAL_TRAIN_ROWS: 40 < 252");
        var conflict = refused(409, "{\"detail\":\"Job already SUCCEEDED\"}");
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getReason()).isEqualTo("The task state has changed: Job already SUCCEEDED");
        assertThat(refused(422, "{\"detail\":[{\"loc\":[\"body\",\"reason\"],\"msg\":\"Field required\",\"input\":\"private value\"}]}").getReason())
                .isEqualTo("Invalid Local AI request: reason Field required");
    }

    @Test
    void internalsAreHiddenAndTheReasonIsBounded() {
        var reason = refused(400, "{\"detail\":\"SUITE_REJECTED http://trainer.internal:8765/x?key=1 token=abc123 " + TOKEN
                + " Bearer xyz C:\\\\data\\\\model.joblib /srv/lab/model.joblib\\n" + "0123456789abcdef".repeat(4) + "\"}").getReason();
        assertThat(reason).contains("SUITE_REJECTED")
                .doesNotContain("trainer.internal", "abc123", TOKEN, "xyz", "model.joblib", "0123456789abcdef", "\n");
        assertThat(refused(400, "{\"detail\":\"" + "word ".repeat(200) + "\"}").getReason()).hasSizeLessThan(240);
        assertThat(refused(400, "<html>proxy</html>").getReason()).isEqualTo("Invalid Local AI request");
        assertThat(refused(400, "").getReason()).isEqualTo("Invalid Local AI request");
    }

    @Test
    void serverFailuresStayGeneric() {
        var failure = refused(500, "{\"detail\":\"Traceback secret\"}");
        assertThat(failure.getStatusCode().value()).isEqualTo(502);
        assertThat(failure.getReason()).isEqualTo("Local AI returned HTTP 500");
    }

    @Test
    void auditEventsKeepTheArtifactHash() {
        status = 200;
        body = "{\"events\":[{\"action\":\"PUBLISH\",\"actor\":\"operator\",\"artifact_sha256\":\"abc\"},{\"action\":\"DISABLE\",\"artifact_sha256\":null}]}";
        var events = controller.marketEvents("suite-v2").path("events");
        assertThat(events.path(0).path("artifact_sha256").asText()).isEqualTo("abc");
        assertThat(events.path(1).path("artifact_sha256").isNull()).isTrue();
    }
}
