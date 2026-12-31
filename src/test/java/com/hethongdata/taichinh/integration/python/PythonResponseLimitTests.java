package com.hethongdata.taichinh.integration.python;

import com.hethongdata.taichinh.application.port.error.ExternalErrorCategory;
import com.hethongdata.taichinh.application.port.error.ExternalFetchException;
import com.hethongdata.taichinh.application.port.model.ExternalFetchRequest;
import com.hethongdata.taichinh.application.port.model.ExternalOperation;
import java.io.InputStream;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class PythonResponseLimitTests {
    private static final int LIMIT = 32 * 1024 * 1024;
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private PythonExternalFinancialDataAdapter adapter() {
        var properties = new PythonFinancialDataProperties();
        properties.setBaseUrl(URI.create("http://127.0.0.1:9"));
        return new PythonExternalFinancialDataAdapter(builder.build(), properties, new SensitiveHeaderSanitizer());
    }
    private final ExternalFetchRequest request = new ExternalFetchRequest(ExternalOperation.HEALTH, null, null, null, null, null, Map.of());

    @Test void ordinaryResponseStillPasses() {
        server.expect(anything()).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThat(adapter().fetch(request).rawBody()).isEqualTo("{}");
        server.verify();
    }

    @Test void oversizedContentLengthIsRejected() {
        server.expect(anything()).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON).header("Content-Length", String.valueOf(LIMIT + 1)));
        reject();
    }

    @Test void unknownLengthStreamIsBounded() {
        server.expect(anything()).andRespond(req -> new MockClientHttpResponse(new InputStream() {
            private int remaining = LIMIT + 1;
            @Override public int read() { return remaining-- > 0 ? 65 : -1; }
            @Override public int read(byte[] bytes, int off, int len) {
                if (remaining <= 0) return -1;
                int n = Math.min(remaining, len);
                java.util.Arrays.fill(bytes, off, off + n, (byte) 65);
                remaining -= n; return n;
            }
        }, HttpStatus.OK));
        reject();
    }

    @Test void quarterlyRatioJobAsksForQuarterlyData() {
        assertThat(adapter().resolveUri(new ExternalFetchRequest(ExternalOperation.RATIO, "vnstock", "FPT", null, null, null,
                Map.of("period", "quarter"))).toString()).endsWith("/api/v1/vnstock/equities/FPT/ratio?period=quarter");
        assertThat(adapter().resolveUri(new ExternalFetchRequest(ExternalOperation.RATIO, "vndirect", "FPT", null, null, null,
                Map.of())).toString()).endsWith("/api/v1/vndirect/equities/FPT/ratios");
    }

    @Test void gatewayStatusKeepsTimeoutApartFromBadSourceData() {
        assertThat(ExternalErrorCategory.fromHttpStatus(504)).isEqualTo(ExternalErrorCategory.TIMEOUT);
        assertThat(ExternalErrorCategory.fromHttpStatus(502)).isEqualTo(ExternalErrorCategory.UPSTREAM_SERVER);
        assertThat(ExternalErrorCategory.fromHttpStatus(429)).isEqualTo(ExternalErrorCategory.RATE_LIMIT);
        assertThat(ExternalErrorCategory.fromHttpStatus(422)).isEqualTo(ExternalErrorCategory.UPSTREAM_CLIENT);
    }

    @Test void kbsAndCafeFOnlySupportIndexOhlcv() {
        var adapter = adapter();
        for (String provider : new String[]{"kbs", "cafef"}) {
            for (ExternalOperation operation : new ExternalOperation[]{ExternalOperation.INDEX_LIST, ExternalOperation.INDEX_LATEST, ExternalOperation.INDEX_MEMBERS}) {
                String symbol = operation == ExternalOperation.INDEX_LIST ? null : "VNINDEX";
                var unsupported = new ExternalFetchRequest(operation, provider, symbol, null, null, null, Map.of());
                assertThatThrownBy(() -> adapter.fetch(unsupported)).isInstanceOf(IllegalArgumentException.class);
            }
            var supported = new ExternalFetchRequest(ExternalOperation.INDEX_OHLCV, provider, "VNINDEX", null, null, "1d", Map.of());
            assertThat(adapter.resolveUri(supported).getPath()).isEqualTo("/api/v1/" + provider + "/indices/VNINDEX/ohlcv");
        }
        var vnstock = new ExternalFetchRequest(ExternalOperation.INDEX_LIST, "vnstock", null, null, null, null, Map.of());
        assertThat(adapter.resolveUri(vnstock).getPath()).isEqualTo("/api/v1/vnstock/indices");
        server.verify();
    }
    private void reject() {
        assertThatThrownBy(() -> adapter().fetch(request)).isInstanceOfSatisfying(ExternalFetchException.class,
                ex -> assertThat(ex.category()).isEqualTo(ExternalErrorCategory.PROTOCOL));
        server.verify();
    }
}
