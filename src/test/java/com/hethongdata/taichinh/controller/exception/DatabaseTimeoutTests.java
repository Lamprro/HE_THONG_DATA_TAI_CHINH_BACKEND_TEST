package com.hethongdata.taichinh.controller.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class DatabaseTimeoutTests {

    @RestController
    static class Probe {
        @GetMapping("/slow-query")
        void slowQuery() {
            throw new IllegalStateException(new SQLException("Internal PostgreSQL details", "57014"));
        }
    }

    @Test
    void returnsRetryableServiceUnavailableForStatementCancellation() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new Probe())
                .setControllerAdvice(new ApiExceptionHandler()).build();
        mvc.perform(get("/slow-query"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.category").value("DB_TIMEOUT"))
                .andExpect(jsonPath("$.message").value(
                        "Truy vấn dữ liệu quá lâu. Vui lòng thử lại hoặc giảm số bản ghi."));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "DB_TIMEOUT_TEST_DB", matches = "1")
    void postgresCancelsStatementAndConnectionCanBeReused() throws Exception {
        var app = new Properties();
        try (var input = new ClassPathResource("application.properties").getInputStream()) {
            app.load(input);
        }
        var local = new Properties();
        try (var input = Files.newInputStream(Path.of(
                System.getProperty("financial.test.config", "application-local.properties")))) {
            local.load(input);
        }

        var config = new HikariConfig();
        config.setJdbcUrl(local.getProperty("spring.datasource.url"));
        config.setUsername(local.getProperty("spring.datasource.username"));
        config.setPassword(local.getProperty("spring.datasource.password"));
        config.setReadOnly(true);
        config.setMaximumPoolSize(1);
        config.setConnectionInitSql(app.getProperty("spring.datasource.hikari.connection-init-sql"));

        try (var pool = new HikariDataSource(config);
                var connection = pool.getConnection();
                var statement = connection.createStatement()) {
            try (var setting = statement.executeQuery("SHOW statement_timeout")) {
                assertThat(setting.next()).isTrue();
                assertThat(setting.getString(1)).isEqualTo("15s");
            }
            assertThatExceptionOfType(SQLException.class)
                    .isThrownBy(() -> statement.execute("SELECT pg_sleep(16)"))
                    .satisfies(error -> assertThat(error.getSQLState()).isEqualTo("57014"));
            try (var result = statement.executeQuery("SELECT 1")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isEqualTo(1);
            }
        }
    }
}
