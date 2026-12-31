package com.hethongdata.taichinh.service.user;

import com.hethongdata.taichinh.support.TestDatabaseConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.repository.jpa.LocalAiPublicationRepository;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties={"spring.jpa.hibernate.ddl-auto=none","spring.sql.init.mode=never"})
@AutoConfigureTestDatabase(replace=AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named="LOCAL_AI_TEST_RESULT", matches=".+")
class LocalAiPublicationDatabaseTests {
    @Autowired JdbcTemplate db;
    @Autowired LocalAiPublicationRepository records;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) throws Exception {
        var config = TestDatabaseConfig.load();
        for (String name : List.of("url","username","password")) {
            String key = "spring.datasource." + name;
            properties.add(key, () -> config.getProperty(key));
        }
    }

    @Test void realSnapshotCanBePublishedPagedAndHiddenInAnIsolatedSchema() throws Exception {
        String schema = "local_ai_test_" + UUID.randomUUID().toString().replace("-", "");
        db.execute("create schema " + schema);
        db.execute("set local search_path to " + schema);
        db.execute("create table companies(id uuid primary key, legal_name text)");
        db.execute("create table securities(id uuid primary key, company_id uuid, symbol text, exchange text)");
        db.execute(Files.readString(Path.of("src/main/resources/db/manual/V20261201_01__local_ai_public_forecasts.sql")));
        var id = UUID.randomUUID();
        db.update("insert into companies values (?, 'Vinamilk')", id);
        db.update("insert into securities values (?, ?, 'VNM', 'HOSE')", id, id);
        var mapper = new ObjectMapper();
        var service = new LocalAiPublicationService(records, null, mapper);
        var raw = mapper.readTree(Files.readString(Path.of(System.getenv("LOCAL_AI_TEST_RESULT"))));
        service.show(id, "first", "VNM", raw, "admin");
        service.show(id, "first", "VNM", raw, "admin");
        var result = records.published(id, PageRequest.of(0, 1));
        assertThat(result.getTotalElements()).isEqualTo(1);
        var saved = mapper.readTree(result.getContent().getFirst());
        assertThat(saved.path("packageVersion").asText()).isEqualTo("first");
        assertThat(saved.path("research").asBoolean()).isTrue();
        assertThat(saved.path("metrics").size()).isEqualTo(9);
        assertThat(saved.toString()).doesNotContain("sha256","request_id","input_hash");
        records.show(id, "older", LocalDate.parse("2024-12-31"), "{}", "admin");
        assertThat(records.published(id, PageRequest.of(0,1)).hasNext()).isTrue();
        assertThat(records.published(id, PageRequest.of(1,1)).getContent()).containsExactly("{\"packageVersion\": \"older\"}");
        service.hide(id,"first","admin");
        assertThat(records.visible(id,"first")).isFalse();
        assertThat(records.published(id, PageRequest.of(0,10)).getContent()).containsExactly("{\"packageVersion\": \"older\"}");
        var managed = service.managed("vn", 0, 1);
        assertThat(managed.total()).isEqualTo(2);
        var hidden = service.managed("VNM", 0, 10).items().stream().filter(v -> v.getVersion().equals("first")).findFirst().orElseThrow();
        assertThat(hidden.getCompany()).isEqualTo("Vinamilk");
        assertThat(hidden.getVisible()).isFalse();
        assertThat(service.managed("FPT", 0, 10).items()).isEmpty();
        assertThat(service.restore(id,"first","admin")).isTrue();
        assertThat(service.restore(id,"first","admin")).isFalse();
        assertThat(records.visible(id,"first")).isTrue();
    }
}
