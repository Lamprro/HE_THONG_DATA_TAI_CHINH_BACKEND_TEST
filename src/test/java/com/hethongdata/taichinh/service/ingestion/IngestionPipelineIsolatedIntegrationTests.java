package com.hethongdata.taichinh.service.ingestion;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hethongdata.taichinh.application.port.ExternalFinancialDataPort;
import com.hethongdata.taichinh.application.port.model.*;
import com.hethongdata.taichinh.application.port.error.ExternalFetchException;
import com.hethongdata.taichinh.application.port.error.ExternalErrorCategory;
import com.hethongdata.taichinh.dto.master.MasterDataDtos.*;
import com.hethongdata.taichinh.scheduler.IngestionJobScheduler;
import com.hethongdata.taichinh.scheduler.SchedulerControls;
import com.hethongdata.taichinh.service.admin.NativeJobGuard;
import com.hethongdata.taichinh.service.master.MasterDataService;
import com.hethongdata.taichinh.service.validation.*;
import com.hethongdata.taichinh.support.*;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Configure, schedule, fetch, validate and activate prices with a mocked provider in a private schema. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
    TestJwt.PROPERTY, "spring.data.redis.database=7",
    "financial.admin.commands.enabled=false", "financial.llm.enabled=false",
    "financial.llm.catalog.seed-enabled=false", "financial.llm.scheduler.enabled=false",
    "financial.news-recovery.scheduler.enabled=false", "financial.ingestion.scheduler.enabled=false",
    "financial.ingestion.scheduler.poll-interval=3600000", "financial.validation.scheduler.enabled=false",
    "financial.validation.catalog.seed-enabled=false", "financial.ingestion.catalog.seed-enabled=false",
    "financial.master-data.catalog.seed-enabled=false"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "DATA_ENRICHMENT_TEST_DB", matches = "1")
class IngestionPipelineIsolatedIntegrationTests {
    static final String SCHEMA = "ingestion_test_" + UUID.randomUUID().toString().replace("-", "");
    static final Properties CONFIG = new Properties();
    static final Instant NINE_AM_VIETNAM = Instant.parse("2026-03-03T02:00:00Z");
    static String url;

    static Connection connect() throws Exception {
        return DriverManager.getConnection(url, CONFIG.getProperty("spring.datasource.username"),
                CONFIG.getProperty("spring.datasource.password"));
    }

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry properties) throws Exception {
        TestDatabaseConfig.register(properties);
        CONFIG.putAll(TestDatabaseConfig.load());
        url = CONFIG.getProperty("spring.datasource.url");
        try (var c = connect(); var s = c.createStatement()) {
            s.execute("CREATE SCHEMA " + SCHEMA);
            var tables = new ArrayList<String>();
            try (var r = s.executeQuery("SELECT tablename FROM pg_tables WHERE schemaname='public'")) {
                while (r.next()) tables.add(r.getString(1));
            }
            for (var table : tables)
                s.execute("CREATE TABLE " + SCHEMA + "." + table + " (LIKE public." + table + " INCLUDING ALL)");
            s.execute("SET search_path TO " + SCHEMA);
            s.execute(Files.readString(Path.of("src/main/resources/db/manual/V20261017_01__training_data_quality.sql")));
            s.execute("DELETE FROM validation_rules");
            s.execute("INSERT INTO validation_rules SELECT * FROM public.validation_rules");
            IsolatedSchemaSupport.detachSequences(c, SCHEMA);
        }
        properties.add("spring.datasource.url",
                () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
    }

    @AfterAll
    static void cleanup() throws Exception {
        if (url != null && SCHEMA.matches("ingestion_test_[a-f0-9]{32}"))
            try (var c = connect(); var s = c.createStatement()) { s.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }
    }

    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;
    @Autowired MasterDataService master;
    @Autowired DataSourcePersistenceService sources;
    @Autowired IngestionJobService jobs;
    @Autowired IngestionJobScheduler scheduler;
    @Autowired IngestionService ingestion;
    @Autowired com.hethongdata.taichinh.service.admin.AdminPipelineService pipeline;
    @Autowired com.hethongdata.taichinh.service.admin.AdminCommandService commands;
    @Autowired com.hethongdata.taichinh.repository.jpa.master.SecurityJpaRepository listings;
    @Autowired SchedulerControls controls;
    @Autowired StringRedisTemplate redis;
    @Autowired NativeJobGuard guard;
    @Autowired ValidationJobService validation;
    @Autowired ValidationRuleCatalogService rules;
    @MockitoBean ExternalFinancialDataPort provider;
    UUID security;
    UUID fetchJob;
    UUID buildJob;

    @BeforeEach
    void setup() throws Exception {
        assertThat(db.queryForObject("SELECT current_schema()", String.class)).isEqualTo(SCHEMA);
        db.execute("ALTER TABLE market_prices DROP CONSTRAINT IF EXISTS fixture_reject_price");
        db.execute("TRUNCATE validation_results,market_prices,raw_payloads,data_versions,ingestion_runs,ingestion_jobs,"
                + "financial_statement_items,financial_statements,financial_periods,"
                + "admin_commands,data_correction_audit,securities,companies,data_sources");
        redis.delete("financial:schedulers:enabled");
        clock(Instant.now());
        rules.seed();
        UUID company = master.createCompany(new CompanyRequest(null, "FPT", "Isolated synthetic fixture",
                null, null, null, null, null, null, null, null, "LISTED", null, null)).id();
        security = master.createSecurity(new SecurityRequest(company, "FPT", "HOSE", "STOCK", null, "VND",
                null, null, null, null, null, true)).id();
        db.update("DELETE FROM ingestion_jobs");
        sources.upsert("PYTHON_GATEWAY", "Fixture gateway", "API", null, "gateway", false, "UNKNOWN", true);
        fetchJob = createJob("VNDIRECT", "FIXTURE_FPT_OHLCV", "0 0 2 * * *",
                json.createObjectNode().put("operation", "OHLCV").put("provider", "vndirect").put("symbol", "FPT"));
        buildJob = createJob("PYTHON_GATEWAY", "MARKET_PRICE_BUILD", null,
                json.createObjectNode().put("workflow", "MARKET_PRICE_BUILD"));
        when(provider.resolveUri(any())).thenReturn(URI.create("https://isolated.invalid/ohlcv"));
        reply(100);
    }

    void clock(Instant now) {
        ReflectionTestUtils.setField(jobs, "clock", Clock.fixed(now, ZoneOffset.UTC));
        ReflectionTestUtils.setField(ingestion, "clock", Clock.fixed(now, ZoneOffset.UTC));
    }

    UUID createJob(String source, String code, String cron, JsonNode parameters) throws Exception {
        var body = admin(post("/api/ingestion-jobs"), jobRequest(source, code, cron, parameters))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).path("id").asText());
    }

    ObjectNode jobRequest(String source, String code, String cron, JsonNode parameters) {
        var body = json.createObjectNode().put("dataSourceCode", source).put("code", code).put("name", code)
                .put("datasetType", "MARKET_PRICE").put("cronExpression", cron).put("active", true);
        body.set("parameters", parameters);
        return body;
    }

    ResultActions admin(MockHttpServletRequestBuilder request, JsonNode body) throws Exception {
        return send(request, "ADMIN", body);
    }

    ResultActions send(MockHttpServletRequestBuilder request, String role, JsonNode body) throws Exception {
        request.header("Authorization", "Bearer " + TestJwt.accessToken("operator", role));
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body.toString());
        return mvc.perform(request);
    }

    ObjectNode prices(int close) {
        var body = json.createObjectNode().put("schema_version", "market_price.v1").put("price_unit", "VND")
                .put("provider", "vndirect").put("dataset", "equity_ohlcv").put("retrieved_at", Instant.now().toString())
                .put("symbol", "FPT").put("count", 1);
        body.putArray("data").addObject().put("symbol", "FPT").put("date", "2026-03-02")
                .put("open_price", close).put("high_price", close).put("low_price", close).put("close_price", close)
                .put("adjusted_close", close);
        return body;
    }

    void reply(int close) { reply(prices(close), 200); }

    void reply(JsonNode body, int status) {
        doAnswer(call -> response(body, status)).when(provider).fetch(any());
    }

    ExternalFetchResponse response(JsonNode body, int status) {
        return new ExternalFetchResponse(ExternalOperation.OHLCV, "vndirect",
                URI.create("https://isolated.invalid/ohlcv"), status, "application/json", Map.of(),
                body.toString(), Instant.now());
    }

    int count(String sql, Object... args) { return db.queryForObject("SELECT count(*) FROM " + sql, Integer.class, args); }

    BigDecimal canonicalClose() {
        return db.queryForObject("SELECT close_price FROM market_prices WHERE is_canonical", BigDecimal.class);
    }

    String fetchValidateBuild() {
        assertThat(validation.validate(jobs.runNow(fetchJob).rawPayloadId()).status()).isEqualTo("ACCEPTED");
        return jobs.runNow(buildJob).status();
    }

    void schedule(UUID job, Instant configuredAt) {
        db.update("UPDATE ingestion_jobs SET created_at=?,updated_at=? WHERE id=?",
                Timestamp.from(configuredAt), Timestamp.from(configuredAt), job);
        controls.setEnabled(SchedulerControls.Group.INGESTION, true);
    }

    // ---- configuration

    @Test
    void sourceAndJobChangesAreReadBackWithTheirActor() throws Exception {
        var source = json.createObjectNode().put("code", "VNDIRECT").put("name", "VNDirect reviewed")
                .put("sourceType", "API").put("provider", "vndirect").put("official", false).put("active", true);
        send(post("/api/data-sources"), "USER", source).andExpect(status().isForbidden());
        admin(post("/api/data-sources"), source).andExpect(status().isCreated());
        assertThat(db.queryForObject("SELECT name FROM data_sources WHERE code='VNDIRECT'", String.class))
                .isEqualTo("VNDirect reviewed");
        var change = db.queryForMap("SELECT principal,status,request_json->'before'->>'name' AS old_name,"
                + "request_json->'after'->>'name' AS new_name,finished_at FROM admin_commands WHERE action='SOURCE_CONFIG'");
        assertThat(change).containsEntry("principal", "operator").containsEntry("status", "SUCCEEDED")
                .containsEntry("old_name", "VNDirect").containsEntry("new_name", "VNDirect reviewed");
        assertThat(change.get("finished_at")).isNotNull();

        admin(patch("/api/ingestion-jobs/" + fetchJob + "/activation"), json.createObjectNode().put("active", false))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        assertThat(count("admin_commands WHERE action='JOB_CONFIG' AND principal='operator' AND resource_key=?"
                + " AND request_json->'before'->>'active'='true' AND request_json->'after'->>'active'='false'",
                "job:" + fetchJob)).isEqualTo(1);
    }

    @Test
    void disabledSourceIsNeverCalledAndBackgroundReconciliationKeepsItOff() throws Exception {
        db.update("UPDATE data_sources SET is_active=false WHERE code='VNDIRECT'");
        admin(post("/api/ingestion-jobs/" + fetchJob + "/run"), null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Data source is inactive"));
        schedule(fetchJob, NINE_AM_VIETNAM.minusSeconds(3600));
        clock(NINE_AM_VIETNAM);
        scheduler.poll();
        assertThat(count("ingestion_runs")).isZero();
        verify(provider, never()).fetch(any());

        master.provisionSecurity(security);
        db.update("UPDATE ingestion_jobs SET is_active=false WHERE code='VNSTOCK_FPT_QUOTE_15M'");
        master.reconcileActiveSecurities();
        assertThat(count("data_sources WHERE code='VNDIRECT' AND NOT is_active")).isEqualTo(1);
        assertThat(count("ingestion_jobs WHERE code='VNSTOCK_FPT_QUOTE_15M' AND NOT is_active")).isEqualTo(1);
        assertThat(count("ingestion_jobs WHERE code LIKE 'VNDIRECT_FPT_%'")).isZero();
    }

    @Test
    void unknownSourceSymbolExchangeOrOperationLeavesTheJobUnchanged() throws Exception {
        String before = db.queryForObject("SELECT to_jsonb(j)::text FROM ingestion_jobs j WHERE id=?", String.class, fetchJob);
        var good = json.createObjectNode().put("operation", "OHLCV").put("symbol", "FPT");
        for (var request : List.of(
                jobRequest("NO_SUCH_SOURCE", "FIXTURE_FPT_OHLCV", "0 0 3 * * *", good),
                jobRequest("VNDIRECT", "FIXTURE_FPT_OHLCV", "0 0 3 * * *", good.deepCopy().put("symbol", "NOPE")),
                jobRequest("VNDIRECT", "FIXTURE_FPT_OHLCV", "0 0 3 * * *", good.deepCopy().put("exchange", "HNX")),
                jobRequest("VNDIRECT", "FIXTURE_FPT_OHLCV", "0 0 3 * * *", good.deepCopy().put("operation", "GUESS"))))
            admin(put("/api/ingestion-jobs/" + fetchJob), request).andExpect(status().isBadRequest());
        assertThat(db.queryForObject("SELECT to_jsonb(j)::text FROM ingestion_jobs j WHERE id=?", String.class, fetchJob))
                .isEqualTo(before);
        assertThat(count("data_sources WHERE code='NO_SUCH_SOURCE'")).isZero();
        assertThat(count("ingestion_jobs")).isEqualTo(2);
    }

    // ---- schedule

    @Test
    void nineAmVietnamRunsOnceAndRecordsRawTime() {
        schedule(fetchJob, NINE_AM_VIETNAM.minusSeconds(3600));
        clock(NINE_AM_VIETNAM.minusSeconds(1));
        scheduler.poll();
        assertThat(count("ingestion_runs")).isZero();
        clock(NINE_AM_VIETNAM);
        scheduler.poll();
        scheduler.poll();
        assertThat(count("ingestion_runs WHERE ingestion_job_id=? AND trigger_type='SCHEDULED' AND status='SUCCESS'"
                + " AND started_at IS NOT NULL AND finished_at IS NOT NULL", fetchJob)).isEqualTo(1);
        assertThat(count("ingestion_runs")).isEqualTo(1);
        assertThat(count("raw_payloads WHERE fetched_at IS NOT NULL")).isEqualTo(1);
        verify(provider, times(1)).fetch(any());

        // The recorded start belongs to that period, so the next one is due a day later.
        db.update("UPDATE ingestion_runs SET started_at=?", Timestamp.from(NINE_AM_VIETNAM));
        clock(NINE_AM_VIETNAM.plus(Duration.ofDays(1)).minusSeconds(1));
        scheduler.poll();
        assertThat(count("ingestion_runs")).isEqualTo(1);
        clock(NINE_AM_VIETNAM.plus(Duration.ofDays(1)));
        scheduler.poll();
        assertThat(count("ingestion_runs")).isEqualTo(2);
    }

    @Test
    void tickThatSawTheJobDueBeforeAnotherInstanceFinishedDoesNotRunItAgain() {
        schedule(fetchJob, NINE_AM_VIETNAM.minusSeconds(3600));
        clock(NINE_AM_VIETNAM);
        var lateGuard = mock(NativeJobGuard.class);
        when(lateGuard.run(any(), any())).thenAnswer(call -> {
            // The other instance completes the period between this tick's due check and its lock.
            ReflectionTestUtils.setField(jobs, "jobGuard", guard);
            scheduler.poll();
            return guard.run(call.getArgument(0), call.getArgument(1));
        });
        ReflectionTestUtils.setField(jobs, "jobGuard", lateGuard);
        try {
            scheduler.poll();
        } finally {
            ReflectionTestUtils.setField(jobs, "jobGuard", guard);
        }
        assertThat(count("ingestion_runs")).isEqualTo(1);
        verify(provider, times(1)).fetch(any());
    }

    @Test
    void enablingAJobWaitsForItsNextPeriodAndRecoveryDoesNotDuplicate() throws Exception {
        schedule(fetchJob, NINE_AM_VIETNAM.minusSeconds(3600));
        doThrow(new ExternalFetchException(ExternalErrorCategory.TIMEOUT, null, "fixture timeout")).when(provider).fetch(any());
        clock(NINE_AM_VIETNAM);
        scheduler.poll();
        assertThat(count("ingestion_runs WHERE status='FAILED'")).isEqualTo(1);
        db.update("UPDATE ingestion_runs SET started_at=?", Timestamp.from(NINE_AM_VIETNAM));

        db.update("UPDATE ingestion_jobs SET is_active=false");
        clock(NINE_AM_VIETNAM.plus(Duration.ofDays(3)));
        scheduler.poll();
        assertThat(count("ingestion_runs")).isEqualTo(1);

        reply(100);
        Instant enabledAt = NINE_AM_VIETNAM.plus(Duration.ofDays(3)).plusSeconds(1800);
        admin(patch("/api/ingestion-jobs/" + fetchJob + "/activation"), json.createObjectNode().put("active", true))
                .andExpect(status().isOk());
        db.update("UPDATE ingestion_jobs SET updated_at=? WHERE id=?", Timestamp.from(enabledAt), fetchJob);
        clock(enabledAt.plusSeconds(60));
        scheduler.poll();
        assertThat(count("ingestion_runs")).isEqualTo(1);
        clock(NINE_AM_VIETNAM.plus(Duration.ofDays(4)));
        scheduler.poll();
        scheduler.poll();
        assertThat(count("ingestion_runs")).isEqualTo(2);
        assertThat(count("raw_payloads")).isEqualTo(1);
    }

    @Test
    void schedulerSwitchIsIndependentAuditedAndClosedWhenRedisIsDown() throws Exception {
        String path = "/api/admin/console/runtime/schedulers/ingestion";
        send(patch(path), "USER", json.createObjectNode().put("enabled", true)).andExpect(status().isForbidden());
        assertThat(controls.enabled(SchedulerControls.Group.INGESTION)).isFalse();
        controls.setEnabled(SchedulerControls.Group.MACRO, true);
        admin(patch(path), json.createObjectNode().put("enabled", true)).andExpect(status().isOk());
        assertThat(controls.enabled(SchedulerControls.Group.INGESTION)).isTrue();
        assertThat(controls.enabled(SchedulerControls.Group.MACRO)).isTrue();
        assertThat(count("admin_commands WHERE action='SCHEDULER_SET' AND principal='operator'"
                + " AND resource_key='scheduler:ingestion'")).isEqualTo(1);
        assertThat(count("ingestion_runs")).isZero();

        var down = mock(StringRedisTemplate.class);
        when(down.opsForHash()).thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("fixture outage"));
        db.update("UPDATE ingestion_jobs SET created_at=?,updated_at=? WHERE id=?",
                Timestamp.from(NINE_AM_VIETNAM.minusSeconds(3600)), Timestamp.from(NINE_AM_VIETNAM.minusSeconds(3600)), fetchJob);
        clock(NINE_AM_VIETNAM);
        ReflectionTestUtils.setField(controls, "redis", down);
        try {
            scheduler.poll();
            admin(patch(path), json.createObjectNode().put("enabled", false)).andExpect(status().isServiceUnavailable());
        } finally {
            ReflectionTestUtils.setField(controls, "redis", redis);
        }
        assertThat(count("ingestion_runs")).isZero();
        assertThat(count("admin_commands WHERE action='SCHEDULER_SET'")).isEqualTo(1);
        assertThat(controls.enabled(SchedulerControls.Group.INGESTION)).isTrue();
    }

    @Test
    void runInterruptedByACrashIsNotRepeatedInItsPeriodAndDoesNotBlockTheNextOne() {
        schedule(fetchJob, NINE_AM_VIETNAM.minusSeconds(3600));
        clock(NINE_AM_VIETNAM);
        scheduler.poll();
        // The process died before finishing this run.
        db.update("UPDATE ingestion_runs SET status='RUNNING',finished_at=NULL,started_at=?", Timestamp.from(NINE_AM_VIETNAM));
        clock(NINE_AM_VIETNAM.plusSeconds(600));
        scheduler.poll();
        assertThat(count("ingestion_runs")).isEqualTo(1);
        clock(NINE_AM_VIETNAM.plus(Duration.ofDays(1)));
        scheduler.poll();
        assertThat(count("ingestion_runs WHERE status='SUCCESS'")).isEqualTo(1);
        assertThat(count("ingestion_runs")).isEqualTo(2);
    }

    @Test
    void halfPastMidnightInVietnamUsesTheNewVietnamDate() throws Exception {
        UUID midnight = createJob("VNDIRECT", "FIXTURE_FPT_MIDNIGHT", "0 30 17 * * *", json.createObjectNode()
                .put("operation", "OHLCV").put("provider", "vndirect").put("symbol", "FPT").put("lookbackDays", 5));
        db.update("UPDATE ingestion_jobs SET is_active=false WHERE id<>?", midnight);
        Instant halfPast = Instant.parse("2026-03-03T17:30:00Z"); // 00:30 on 4 March in Vietnam, still 3 March in UTC
        schedule(midnight, halfPast.minusSeconds(3600));
        clock(halfPast.minusSeconds(1));
        scheduler.poll();
        assertThat(count("ingestion_runs")).isZero();
        clock(halfPast);
        scheduler.poll();
        scheduler.poll();
        assertThat(count("ingestion_runs WHERE ingestion_job_id=? AND status='SUCCESS'", midnight)).isEqualTo(1);
        var request = org.mockito.ArgumentCaptor.forClass(ExternalFetchRequest.class);
        verify(provider, times(1)).fetch(request.capture());
        assertThat(request.getValue().endDate()).isEqualTo(LocalDate.of(2026, 3, 4));
        assertThat(request.getValue().startDate()).isEqualTo(LocalDate.of(2026, 2, 27));
    }

    // ---- run, validate, activate

    @Test
    void sourceRateLimitBehindTheGatewayKeepsItsCause() throws Exception {
        for (String reason : List.of("HTTP_429", "RATE_LIMIT_EXCEEDED")) {
            var body = json.createObjectNode();
            body.putObject("detail").put("provider", "vndirect").put("provider_error", reason);
            reply(body, 502);
            assertThatThrownBy(() -> jobs.runNow(fetchJob)).isInstanceOfSatisfying(IngestionExecutionException.class, failure -> {
                assertThat(failure.category()).isEqualTo(ExternalErrorCategory.RATE_LIMIT);
                assertThat(failure.upstreamStatus()).isEqualTo(reason.startsWith("HTTP") ? 429 : 502);
            });
        }
        assertThat(count("ingestion_runs WHERE status='FAILED' AND response_http_status=502"
                + " AND metadata->>'errorCategory'='RATE_LIMIT' AND metadata->>'upstreamStatus'='429'"
                + " AND error_message='Upstream returned HTTP 429'")).isEqualTo(1);
        assertThat(count("ingestion_jobs WHERE id=? AND is_active", fetchJob)).isEqualTo(1);
        var invalid = json.createObjectNode();
        invalid.putObject("detail").put("provider_error", "INVALID_JSON");
        reply(invalid, 502);
        assertThatThrownBy(() -> jobs.runNow(fetchJob)).isInstanceOfSatisfying(IngestionExecutionException.class,
                failure -> assertThat(failure.category()).isEqualTo(ExternalErrorCategory.UPSTREAM_SERVER));
    }

    @Test
    void resultsKeepTheRuleAsItWasApplied() {
        UUID raw = jobs.runNow(fetchJob).rawPayloadId();
        validation.validate(raw);
        assertThat(count("validation_results WHERE raw_payload_id=?", raw)).isPositive();
        assertThat(count("validation_results v JOIN validation_rules r ON r.id=v.validation_rule_id WHERE raw_payload_id=?"
                + " AND v.rule_snapshot IS DISTINCT FROM jsonb_build_object('id',r.id,'code',r.code,'executor',r.executor_key,"
                + "'severity',r.severity,'config',r.rule_config)", raw)).isZero();
        assertThat(count("raw_payloads WHERE id=? AND payload=?::jsonb", raw,
                db.queryForObject("SELECT response_snapshot::text FROM ingestion_runs", String.class))).isEqualTo(1);
    }

    ObjectNode statement(int value) {
        var body = json.createObjectNode().put("provider", "vndirect").put("dataset", "balance_sheet").put("symbol", "FPT")
                .put("retrieved_at", Instant.now().toString()).put("count", 1);
        body.putArray("data").addObject().put("itemCode", "12700").put("itemVnName", "Tổng tài sản")
                .put("fiscalDate", "2025-12-31").put("reportType", "QUARTER").put("numericValue", value);
        var metadata = body.putObject("financial_metadata").put("schema_version", "financial.metadata.v1")
                .put("provider", "vndirect").put("currency", "VND").put("unit_scale", 1);
        var evidence = metadata.putObject("evidence");
        evidence.putArray("currency").addObject().put("normalized", "VND");
        evidence.putArray("unit_scale").addObject().put("normalized", 1);
        evidence.putArray("period_basis").addObject().put("normalized", "POINT_IN_TIME");
        return body;
    }

    @Test
    void statementWithoutAStatedUnitIsQuarantinedAndTheOldStatementStaysPublic() throws Exception {
        UUID fetch = createJob("VNDIRECT", "FIXTURE_FPT_BALANCE", null, json.createObjectNode()
                .put("operation", "FINANCIAL_STATEMENT").put("provider", "vndirect").put("symbol", "FPT")
                .set("parameters", json.createObjectNode().put("statement", "balance_sheet")));
        db.update("UPDATE ingestion_jobs SET dataset_type='FINANCIAL_STATEMENT' WHERE id=?", fetch);
        UUID build = createJob("PYTHON_GATEWAY", "FINANCIAL_STATEMENT_BUILD", null, json.createObjectNode());
        reply(statement(500), 200);
        var good = validation.validate(jobs.runNow(fetch).rawPayloadId());
        assertThat(good.status()).isEqualTo("ACCEPTED");
        assertThat(jobs.runNow(build).status()).isEqualTo("SUCCESS");
        String published = "SELECT jsonb_agg(to_jsonb(s))::text FROM financial_statements s WHERE is_canonical AND is_current";
        String before = db.queryForObject(published, String.class);
        assertThat(before).contains("\"unit_scale\": 1");

        var noCurrency = statement(900);
        ((ObjectNode) noCurrency.path("financial_metadata")).putNull("currency");
        var noScale = statement(900);
        ((ObjectNode) noScale.path("financial_metadata")).remove("unit_scale");
        var badScale = statement(900);
        ((ObjectNode) badScale.path("financial_metadata")).put("unit_scale", 0);
        var badCurrency = statement(900);
        ((ObjectNode) badCurrency.path("financial_metadata")).put("currency", "dong");
        var noMetadata = statement(900);
        noMetadata.remove("financial_metadata");
        for (var bad : List.of(noCurrency, noScale, badScale, badCurrency, noMetadata)) {
            reply(bad, 200);
            var raw = jobs.runNow(fetch).rawPayloadId();
            var outcome = validation.validate(raw);
            assertThat(outcome.status()).isEqualTo("REJECTED");
            assertThat(outcome.dataVersionId()).isNull();
            assertThat(count("validation_results WHERE raw_payload_id=? AND rule_code='FINANCIAL_METADATA_VALID'"
                    + " AND result_status='FAIL' AND handling_status='OPEN' AND message IS NOT NULL", raw)).isEqualTo(1);
        }
        assertThat(jobs.runNow(build).status()).isEqualTo("SUCCESS");
        assertThat(db.queryForObject(published, String.class)).isEqualTo(before);

        // Without the rule the builder still refuses it.
        db.update("UPDATE validation_rules SET is_active=false WHERE code='FINANCIAL_METADATA_VALID'");
        try {
            reply(noMetadata, 200);
            validation.validate(jobs.runNow(fetch).rawPayloadId());
            assertThat(jobs.runNow(build).status()).isEqualTo("COMPLETED_WITH_REJECTIONS");
        } finally {
            db.update("UPDATE validation_rules SET is_active=true WHERE code='FINANCIAL_METADATA_VALID'");
        }
        assertThat(db.queryForObject(published, String.class)).isEqualTo(before);
        assertThat(count("data_versions WHERE status='REJECTED' AND notes LIKE '%currency and unit_scale%'")).isEqualTo(1);
    }

    // ---- one ticker on two exchanges

    UUID secondListing() {
        UUID id = UUID.randomUUID(), company = UUID.randomUUID();
        db.update("INSERT INTO companies(id,company_code,legal_name) VALUES (?,'FPT_HNX','Isolated namesake')", company);
        db.update("INSERT INTO securities(id,company_id,symbol,exchange) VALUES (?,?,'FPT','HNX')", id, company);
        return id;
    }

    ObjectNode manual(String operation, String symbol) {
        return json.createObjectNode().put("operation", operation).put("provider", "vndirect")
                .put("dataSourceCode", "VNDIRECT").put("symbol", symbol);
    }

    ObjectNode command(String action, JsonNode input) {
        return json.<ObjectNode>valueToTree(Map.of("action", action, "reason", "fixture",
                "idempotencyKey", UUID.randomUUID())).set("input", input);
    }

    void refusedEverywhere(ObjectNode input, int status, String message) throws Exception {
        admin(post("/api/ingestions/manual"), input).andExpect(status().is(status))
                .andExpect(jsonPath("$.message").value(message));
        ReflectionTestUtils.setField(commands, "enabled", true);
        try {
            for (String action : List.of("MANUAL_INGESTION", "INGEST_VALIDATE_BUILD"))
                admin(post("/api/admin/console/commands"), command(action, input)).andExpect(status().is(status))
                        .andExpect(jsonPath("$.message").value(message));
        } finally {
            ReflectionTestUtils.setField(commands, "enabled", false);
        }
        verify(provider, never()).fetch(any());
        assertThat(count("ingestion_runs")).isZero();
        assertThat(count("admin_commands WHERE action IN ('MANUAL_INGESTION','INGEST_VALIDATE_BUILD')")).isZero();
    }

    @Test
    void manualIngestBelongsToTheChosenExchange() throws Exception {
        UUID hnx = secondListing();
        refusedEverywhere(manual("OHLCV", "FPT"), 409, "Security is ambiguous; specify exchange");
        refusedEverywhere(manual("OHLCV", "FPT").put("exchange", "UPCOM"), 404, "Security symbol not found: FPT on UPCOM");
        refusedEverywhere(manual("OHLCV", "FPT").put("exchange", "NYSE"), 400, "Expected one of [HNX, HOSE, OTC, OTHER, UPCOM]");
        refusedEverywhere(manual("INDEX_OHLCV", "VNINDEX").put("exchange", "HOSE"), 400, "exchange applies only to a security symbol");

        ReflectionTestUtils.setField(commands, "enabled", true);
        try {
            for (String exchange : List.of("HNX", "HOSE"))
                admin(post("/api/admin/console/commands"),
                        command("MANUAL_INGESTION", manual("OHLCV", "FPT").put("exchange", exchange)))
                        .andExpect(status().isAccepted());
        } finally {
            ReflectionTestUtils.setField(commands, "enabled", false);
        }

        createJob("PYTHON_GATEWAY", "FINANCIAL_STATEMENT_BUILD", null, json.createObjectNode());
        var prices = json.treeToValue(manual("OHLCV", "FPT").put("exchange", "hnx"),
                com.hethongdata.taichinh.dto.ingestion.IngestionDtos.ManualIngestionRequest.class);
        assertThat(pipeline.execute(prices, step -> {}).path("status").asText()).isEqualTo("ACTIVATED");
        assertThat(db.queryForList("SELECT DISTINCT security_id FROM market_prices", UUID.class)).containsExactly(hnx);
        reply(statement(500), 200);
        var statements = manual("FINANCIAL_STATEMENT", "FPT").put("exchange", "HNX");
        statements.putObject("parameters").put("statement", "balance_sheet");
        assertThat(pipeline.execute(json.treeToValue(statements,
                com.hethongdata.taichinh.dto.ingestion.IngestionDtos.ManualIngestionRequest.class), step -> {})
                .path("status").asText()).isEqualTo("ACTIVATED");
        assertThat(db.queryForList("SELECT security_id FROM financial_statements", UUID.class)).containsExactly(hnx);
        admin(post("/api/ingestions/manual"), manual("NEWS", "FPT").put("exchange", "HNX")).andExpect(status().isCreated());
        assertThat(count("raw_payloads")).isEqualTo(3);
        assertThat(db.queryForList("SELECT DISTINCT security_id FROM raw_payloads", UUID.class)).containsExactly(hnx);
        assertThat(db.queryForList("SELECT DISTINCT request_query_params->>'exchange' FROM ingestion_runs"
                + " WHERE request_query_params->>'operation' IS NOT NULL", String.class)).containsExactly("HNX");

        // A replay keeps the exchange of the original run.
        UUID run = db.queryForObject("SELECT ingestion_run_id FROM raw_payloads WHERE entity_type='NEWS'", UUID.class);
        db.update("DELETE FROM admin_commands");
        ReflectionTestUtils.setField(commands, "enabled", true);
        try {
            admin(post("/api/admin/console/commands"), command("REPLAY_RUN", json.createObjectNode().put("runId", run.toString())))
                    .andExpect(status().isAccepted());
        } finally {
            ReflectionTestUtils.setField(commands, "enabled", false);
        }
    }

    @Test
    void referenceDataAndIndexMembersUseTheChosenListing() throws Exception {
        UUID hnx = secondListing();
        createJob("PYTHON_GATEWAY", "SECURITY_REFERENCE_BUILD", null, json.createObjectNode());
        var body = json.createObjectNode().put("provider", "vndirect").put("dataset", "company").put("symbol", "FPT")
                .put("count", 1).put("retrieved_at", Instant.now().toString());
        body.putArray("data").addObject().put("code", "FPT").put("listedDate", "2020-01-01");
        reply(body, 200);
        var request = json.treeToValue(manual("COMPANY", "FPT").put("exchange", "HNX"),
                com.hethongdata.taichinh.dto.ingestion.IngestionDtos.ManualIngestionRequest.class);
        assertThat(pipeline.execute(request, step -> {}).path("status").asText()).isEqualTo("ACTIVATED");
        assertThat(db.queryForList("SELECT security_id FROM security_reference_observations", UUID.class)).containsExactly(hnx);
        assertThat(listings.findIndexMember("FPT", "HNX").orElseThrow().getId()).isEqualTo(hnx);
        assertThat(listings.findIndexMember("FPT", "HOSE").orElseThrow().getId()).isEqualTo(security);
    }

    @Test
    void jobsBelongToTheChosenExchange() throws Exception {
        UUID hnx = secondListing();
        var parameters = json.createObjectNode().put("operation", "OHLCV").put("provider", "vndirect").put("symbol", "FPT");
        admin(post("/api/ingestion-jobs"), jobRequest("VNDIRECT", "FIXTURE_HNX", null, parameters))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Security is ambiguous; specify exchange"));
        // Saved while the ticker had one listing.
        admin(post("/api/ingestion-jobs/" + fetchJob + "/run"), null).andExpect(status().isConflict());
        verify(provider, never()).fetch(any());
        assertThat(count("ingestion_runs")).isZero();

        UUID job = createJob("VNDIRECT", "FIXTURE_HNX", null, parameters.put("exchange", "HNX"));
        assertThat(validation.validate(jobs.runNow(job).rawPayloadId()).status()).isEqualTo("ACCEPTED");
        assertThat(jobs.runNow(buildJob).status()).isEqualTo("SUCCESS");
        assertThat(db.queryForList("SELECT security_id FROM market_prices", UUID.class)).containsExactly(hnx);

        admin(get("/api/admin/market-prices/FPT"), null).andExpect(status().isConflict());
        admin(get("/api/admin/market-prices/FPT?exchange=HNX"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1));
        admin(get("/api/admin/market-prices/FPT?exchange=HOSE"), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void anUnlinkedPayloadOfAnAmbiguousTickerIsRejectedInsteadOfFailing() {
        UUID raw = jobs.runNow(fetchJob).rawPayloadId();
        secondListing();
        db.update("UPDATE raw_payloads SET security_id=NULL WHERE id=?", raw);
        assertThat(validation.validate(raw).status()).isEqualTo("REJECTED");
        assertThat(count("validation_results WHERE raw_payload_id=? AND result_status='FAIL'"
                + " AND message='Security is ambiguous; specify exchange'", raw)).isEqualTo(1);
    }

    @Test
    void unknownSymbolsAndFieldsAreRefusedBeforeTheProviderIsCalled() throws Exception {
        refusedEverywhere(manual("OHLCV", "NOPE"), 404, "Security symbol not found: NOPE");
        refusedEverywhere(manual("OHLCV", "FPT").put("market", "HOSE"), 400, "Unknown field: market");
        // A company profile may be read before its symbol exists in the master data.
        admin(post("/api/ingestions/manual"), manual("COMPANY", "NOPE")).andExpect(status().isCreated());
        assertThat(count("raw_payloads WHERE entity_type='COMPANY' AND security_id IS NULL")).isEqualTo(1);
    }

    @Test
    void concurrentRunsOfOneJobGiveOneRunAndAnExplicitConflict() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(provider.fetch(any())).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
            return response(prices(100), 200);
        });
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(() -> jobs.runNow(fetchJob));
            assertThat(entered.await(20, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> jobs.runNow(fetchJob)).hasMessageContaining("409");
            release.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS).status()).isEqualTo("SUCCESS");
        } finally {
            release.countDown();
        }
        assertThat(count("ingestion_runs")).isEqualTo(1);
        assertThat(count("raw_payloads")).isEqualTo(1);
    }

    @Test
    void timeoutAndRateLimitKeepTheLastGoodPriceAndStopAfterTheRetryBudget() {
        assertThat(fetchValidateBuild()).isEqualTo("SUCCESS");
        reply(json.createObjectNode().put("error", "slow down"), 429);
        assertThatThrownBy(() -> jobs.runNow(fetchJob)).isInstanceOf(IngestionExecutionException.class);
        assertThat(count("ingestion_runs WHERE status='FAILED' AND response_http_status=429"
                + " AND response_snapshot->>'error'='slow down'")).isEqualTo(1);
        reply(json.createObjectNode().put("detail", "UPSTREAM_TIMEOUT"), 504);
        assertThatThrownBy(() -> jobs.runNow(fetchJob)).isInstanceOfSatisfying(IngestionExecutionException.class,
                failure -> assertThat(failure.category()).isEqualTo(ExternalErrorCategory.TIMEOUT));
        assertThat(count("ingestion_jobs WHERE id=? AND is_active", fetchJob)).isEqualTo(1);
        doThrow(new ExternalFetchException(ExternalErrorCategory.TIMEOUT, null, "fixture timeout")).when(provider).fetch(any());
        for (int attempt = 0; attempt < 8; attempt++)
            assertThatThrownBy(() -> jobs.runNow(fetchJob)).isInstanceOf(IngestionExecutionException.class);
        assertThatThrownBy(() -> jobs.runNow(fetchJob)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inactive");
        assertThat(count("ingestion_runs WHERE status='FAILED' AND error_message IS NOT NULL")).isEqualTo(10);
        assertThat(canonicalClose()).isEqualByComparingTo("100");
        assertThat(count("market_prices")).isEqualTo(1);
    }

    @Test
    void unavailableRetryBudgetNeitherDisablesTheJobNorLosesCommittedData() {
        assertThat(fetchValidateBuild()).isEqualTo("SUCCESS");
        var budget = ReflectionTestUtils.getField(jobs, "retryBudgetService");
        var down = mock(StringRedisTemplate.class);
        when(down.opsForValue()).thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("fixture outage"));
        when(down.delete(any(String.class))).thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("fixture outage"));
        doThrow(new ExternalFetchException(ExternalErrorCategory.TRANSPORT, null, "fixture outage")).when(provider).fetch(any());
        ReflectionTestUtils.setField(budget, "redis", down);
        try {
            assertThatThrownBy(() -> jobs.runNow(fetchJob)).isInstanceOf(IngestionExecutionException.class);
            reply(100);
            assertThat(fetchValidateBuild()).isEqualTo("SUCCESS");
        } finally {
            ReflectionTestUtils.setField(budget, "redis", redis);
        }
        assertThat(count("ingestion_jobs WHERE id=? AND is_active", fetchJob)).isEqualTo(1);
        assertThat(count("market_prices")).isEqualTo(1);
        assertThat(canonicalClose()).isEqualByComparingTo("100");
    }

    @Test
    void invalidRangeOrMissingUnitOrDateIsQuarantinedAndTheOldPriceStaysPublic() {
        assertThat(fetchValidateBuild()).isEqualTo("SUCCESS");
        var highBelowLow = prices(120);
        ((ObjectNode) highBelowLow.path("data").get(0)).put("high_price", 90);
        var noUnit = prices(120);
        noUnit.remove("price_unit");
        var noDate = prices(120);
        ((ObjectNode) noDate.path("data").get(0)).remove("date");
        for (var bad : List.of(highBelowLow, noUnit, noDate)) {
            reply(bad, 200);
            var raw = jobs.runNow(fetchJob).rawPayloadId();
            var outcome = validation.validate(raw);
            assertThat(outcome.status()).isEqualTo("REJECTED");
            assertThat(outcome.dataVersionId()).isNull();
            assertThat(json.valueToTree(db.queryForObject("SELECT payload::text FROM raw_payloads WHERE id=?", String.class, raw))
                    .asText()).isNotBlank();
            assertThat(count("validation_results WHERE raw_payload_id=? AND result_status='FAIL' AND handling_status='OPEN'"
                    + " AND rule_code IS NOT NULL", raw)).isPositive();
        }
        jobs.runNow(buildJob);
        assertThat(canonicalClose()).isEqualByComparingTo("100");
        assertThat(count("market_prices")).isEqualTo(1);
    }

    @Test
    void unverifiedUnitCannotReachCanonicalEvenWithoutThePayloadRule() {
        db.update("DELETE FROM validation_rules WHERE code='MARKET_PRICE_PAYLOAD_VALID'");
        var noUnit = prices(120);
        noUnit.remove("price_unit");
        reply(noUnit, 200);
        assertThat(fetchValidateBuild()).isEqualTo("COMPLETED_WITH_REJECTIONS");
        assertThat(count("market_prices")).isZero();
        assertThat(count("data_versions WHERE status='REJECTED' AND notes LIKE '%price_unit%'")).isEqualTo(1);
        assertThat(count("ingestion_runs WHERE status='FAILED' AND metadata->>'errorCategory'='DATA_REJECTED'"
                + " AND error_message LIKE 'MARKET_PRICE_BUILD rejected version%price_unit%'")).isEqualTo(1);
        var result = pipeline.processRun(jobs.runNow(fetchJob).runId(), ignored -> {});
        assertThat(result.path("status").asText()).isEqualTo("REJECTED");
        assertThat(result.path("reason").asText()).contains("price_unit");
    }

    @Test
    void duplicateThenCorrectionKeepsVersionsAndFailedActivationKeepsTheActiveOne() {
        assertThat(fetchValidateBuild()).isEqualTo("SUCCESS");
        assertThat(fetchValidateBuild()).isEqualTo("SUCCESS");
        assertThat(count("market_prices")).isEqualTo(1);
        assertThat(count("raw_payloads")).isEqualTo(2);
        UUID first = db.queryForObject("SELECT data_version_id FROM market_prices", UUID.class);

        db.execute("ALTER TABLE market_prices ADD CONSTRAINT fixture_reject_price CHECK (close_price<>120)");
        reply(120);
        assertThatThrownBy(this::fetchValidateBuild).isInstanceOfSatisfying(IngestionExecutionException.class, failure -> {
            assertThat(failure.category()).isEqualTo(ExternalErrorCategory.INTERNAL_ERROR);
            assertThat(failure).hasMessageContaining("fixture_reject_price").hasMessageContaining(failure.runId().toString())
                    .hasMessageNotContainingAny("insert", "INSERT", "SQL", "Exception");
            assertThat(count("ingestion_runs WHERE id=? AND status='FAILED' AND error_message=?"
                    + " AND metadata->>'errorCategory'='INTERNAL_ERROR'", failure.runId(), failure.getMessage())).isEqualTo(1);
        });
        assertThat(db.queryForObject("SELECT notes FROM data_versions WHERE status='REJECTED'", String.class))
                .contains("fixture_reject_price").doesNotContainIgnoringCase("insert into");
        assertThat(canonicalClose()).isEqualByComparingTo("100");
        assertThat(db.queryForObject("SELECT data_version_id FROM market_prices", UUID.class)).isEqualTo(first);
        assertThat(db.queryForObject("SELECT status FROM data_versions WHERE id=?", String.class, first)).isEqualTo("ACTIVATED");
        assertThat(count("data_versions WHERE status='REJECTED'")).isEqualTo(1);

        db.execute("ALTER TABLE market_prices DROP CONSTRAINT fixture_reject_price");
        var accepted = validation.validate(jobs.runNow(fetchJob).rawPayloadId());
        assertThat(canonicalClose()).isEqualByComparingTo("100");
        assertThat(jobs.runVersion(buildJob, accepted.dataVersionId()).status()).isEqualTo("SUCCESS");
        assertThat(canonicalClose()).isEqualByComparingTo("120");
        assertThat(db.queryForObject("SELECT data_version_id FROM market_prices", UUID.class)).isEqualTo(accepted.dataVersionId());
        assertThat(count("data_correction_audit WHERE (previous_row->>'close_price')::numeric=100"
                + " AND previous_row->>'data_version_id'=? AND (replacement_row->>'close_price')::numeric=120",
                first.toString())).isEqualTo(1);
    }

    @Test
    void conflictingSourceWaitsForAnAdminDecisionWithReviewerAndTime() throws Exception {
        assertThat(fetchValidateBuild()).isEqualTo("SUCCESS");
        UUID other = createJob("CAFEF", "FIXTURE_CAFEF_OHLCV", null,
                json.createObjectNode().put("operation", "OHLCV").put("provider", "cafef").put("symbol", "FPT"));
        reply(prices(140).put("provider", "cafef"), 200);
        UUID version = validation.validate(jobs.runNow(other).rawPayloadId()).dataVersionId();
        assertThat(jobs.runNow(buildJob).status()).isEqualTo("PENDING_REVIEW");
        assertThat(canonicalClose()).isEqualByComparingTo("100");
        String path = "/api/admin/validation/data-versions/" + version + "/review";
        var decision = json.createObjectNode().put("accept", false).put("reason", "Checked against the exchange");
        send(post(path), "USER", decision).andExpect(status().isForbidden());
        admin(post(path), decision).andExpect(status().isOk());
        assertThat(count("data_versions WHERE id=? AND reviewed_by_user_id=? AND reviewed_at IS NOT NULL AND status='REJECTED'",
                version, TestJwt.USER_ID)).isEqualTo(1);
        assertThat(count("validation_results WHERE rule_code='CROSS_SOURCE_DIFFERENCE' AND result_status='FAIL'"
                + " AND resolved_by_user_id=? AND resolved_at IS NOT NULL", TestJwt.USER_ID)).isEqualTo(1);
        assertThat(canonicalClose()).isEqualByComparingTo("100");
    }

    @Test
    void concurrentValidatorsWriteEachRuleResultOnce() throws Exception {
        UUID raw = jobs.runNow(fetchJob).rawPayloadId();
        try (var pool = Executors.newFixedThreadPool(4)) {
            var start = new CountDownLatch(1);
            var work = new ArrayList<Future<?>>();
            for (int i = 0; i < 4; i++) work.add(pool.submit(() -> { start.await(); return validation.validate(raw); }));
            start.countDown();
            for (var result : work) result.get(20, TimeUnit.SECONDS);
        }
        assertThat(count("(SELECT rule_code FROM validation_results WHERE raw_payload_id=? GROUP BY rule_code"
                + " HAVING count(*)>1) repeated", raw)).isZero();
        assertThat(count("data_versions")).isEqualTo(1);
    }

    @Test
    void aRuleThatCannotRunOnlyFailsItsOwnPayload() {
        UUID good = jobs.runNow(fetchJob).rawPayloadId();
        var news = db.queryForObject("SELECT id FROM data_sources WHERE code='CAFEF'", Long.class);
        UUID run = UUID.randomUUID();
        UUID bad = UUID.randomUUID();
        db.update("INSERT INTO ingestion_runs SELECT (jsonb_populate_record(r,jsonb_build_object('id',?::text,"
                + "'ingestion_job_id',null,'data_source_id',?::text))).* FROM ingestion_runs r", run.toString(), news.toString());
        db.update("INSERT INTO raw_payloads SELECT (jsonb_populate_record(p,jsonb_build_object('id',?::text,"
                + "'ingestion_run_id',?::text,'data_source_id',?::text,'entity_type','NEWS','external_key','fixture-news',"
                + "'payload','{\"data\":[{\"title\":\"a\",\"url\":\"https://cafef.vn/a.chn\",\"publishedAt\":\"02/03/2026 09:00\"}]}'::jsonb))).*"
                + " FROM raw_payloads p", bad.toString(), run.toString(), news.toString());
        String config = db.queryForObject("SELECT rule_config::text FROM validation_rules WHERE code='NEWS_PUBLISHED_AT_VALID'", String.class);
        db.update("UPDATE validation_rules SET rule_config='{}' WHERE code='NEWS_PUBLISHED_AT_VALID'");
        List<com.hethongdata.taichinh.dto.validation.ValidationDtos.ValidationExecutionResponse> outcomes;
        try {
            outcomes = validation.validatePending(50);
        } finally {
            db.update("UPDATE validation_rules SET rule_config=?::jsonb WHERE code='NEWS_PUBLISHED_AT_VALID'", config);
        }
        assertThat(outcomes).extracting(outcome -> outcome.rawPayloadId()).containsExactlyInAnyOrder(good, bad);
        assertThat(count("validation_results WHERE raw_payload_id=? AND result_status='PASS'", good)).isPositive();
        assertThat(count("validation_results WHERE raw_payload_id=? AND rule_code='NEWS_PUBLISHED_AT_VALID'"
                + " AND result_status='FAIL'", bad)).isEqualTo(1);
    }
}
