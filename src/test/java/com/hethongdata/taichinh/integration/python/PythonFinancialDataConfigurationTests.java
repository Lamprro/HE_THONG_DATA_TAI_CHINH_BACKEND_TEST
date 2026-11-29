package com.hethongdata.taichinh.integration.python;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

class PythonFinancialDataConfigurationTests {
    @Test
    void bindsThePythonUrlAndSendsTheConfiguredBearerToken() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/health", exchange -> {
            byte[] body = String.valueOf(exchange.getRequestHeaders().getFirst("Authorization"))
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            String token = "test".repeat(16);
            new ApplicationContextRunner()
                    .withInitializer(new ConfigDataApplicationContextInitializer())
                    .withUserConfiguration(PythonFinancialDataConfiguration.class)
                    .withBean(RestClient.Builder.class, RestClient::builder)
                    .withPropertyValues("PYTHON_SERVICE_URL=" + url, "PYTHON_SERVICE_TOKEN=" + token,
                            "PYTHON_SERVICE_CONNECT_TIMEOUT=3s", "PYTHON_SERVICE_READ_TIMEOUT=12s")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var properties = context.getBean(PythonFinancialDataProperties.class);
                        assertThat(properties.getBaseUrl()).isEqualTo(URI.create(url));
                        assertThat(properties.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                        assertThat(properties.getReadTimeout()).isEqualTo(Duration.ofSeconds(12));
                        String response = context.getBean(RestClient.class).get().uri("/api/v1/health")
                                .retrieve().body(String.class);
                        assertThat(response).isEqualTo("Bearer " + token);
                    });
        } finally {
            server.stop(0);
        }
    }
}
