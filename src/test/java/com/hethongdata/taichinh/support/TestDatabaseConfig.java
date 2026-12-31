package com.hethongdata.taichinh.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Database suites run only against an explicitly named config, never application-local.properties. */
public final class TestDatabaseConfig {
    private TestDatabaseConfig() {}

    public static Properties load() throws IOException {
        String path = System.getProperty("financial.test.config", System.getenv("FINANCIAL_TEST_CONFIG"));
        if (path == null || path.isBlank()) {
            throw new IllegalStateException(
                "Set FINANCIAL_TEST_CONFIG to a properties file that points at an isolated database");
        }
        if (Path.of(path).getFileName().toString().equals("application-local.properties")) {
            throw new IllegalStateException("application-local.properties may point at the shared database");
        }
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(path))) {
            properties.load(reader);
        }
        return properties;
    }

    /** Redirects a whole Spring context to the isolated database with background work switched off. */
    public static void register(DynamicPropertyRegistry registry) throws IOException {
        var config = load();
        for (String name : config.stringPropertyNames()) {
            registry.add(name, () -> config.getProperty(name));
        }
        for (String flag : new String[] {
            "financial.admin.commands.enabled", "financial.admin.schedule.enabled",
            "financial.llm.scheduler.enabled", "financial.ingestion.scheduler.enabled",
            "financial.validation.scheduler.enabled"}) {
            registry.add(flag, () -> "false");
        }
    }
}
