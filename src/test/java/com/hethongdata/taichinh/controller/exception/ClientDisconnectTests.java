package com.hethongdata.taichinh.controller.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.apache.catalina.connector.ClientAbortException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

@ExtendWith(OutputCaptureExtension.class)
class ClientDisconnectTests {
    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void closedConnectionsAreNeitherAnsweredNorLoggedAsErrors(CapturedOutput output) {
        assertThat(handler.ioFailure(new AsyncRequestNotUsableException("closed"), new MockHttpServletResponse())).isNull();
        assertThat(handler.ioFailure(new ClientAbortException("closed"), new MockHttpServletResponse())).isNull();
        assertThat(handler.ioFailure(new IOException("Broken pipe"), response("text/event-stream;charset=UTF-8", true))).isNull();
        assertThat(output.getAll()).doesNotContain("ERROR");
    }

    @Test
    void otherIoFailuresRemainServerErrors(CapturedOutput output) {
        for (var response : new MockHttpServletResponse[] {
            response("application/json", false), response("application/json", true), response("text/event-stream", false)}) {
            assertThat(handler.ioFailure(new IOException("disk failure"), response).getStatusCode().value()).isEqualTo(500);
        }
        assertThat(output.getAll()).contains("ERROR", "disk failure");
    }

    private static MockHttpServletResponse response(String contentType, boolean committed) {
        var response = new MockHttpServletResponse();
        response.setContentType(contentType);
        response.setCommitted(committed);
        return response;
    }
}
