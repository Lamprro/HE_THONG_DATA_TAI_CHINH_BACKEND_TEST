package com.hethongdata.taichinh.service.admin;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.HashOperations;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.hethongdata.taichinh.controller.AuthController;
import com.hethongdata.taichinh.controller.exception.ApiExceptionHandler;
import com.hethongdata.taichinh.entity.account.AccountEntity;
import com.hethongdata.taichinh.entity.account.RoleEntity;
import com.hethongdata.taichinh.repository.jpa.account.AccountJpaRepository;
import com.hethongdata.taichinh.repository.jpa.account.RoleJpaRepository;
import com.hethongdata.taichinh.security.AccountSecurityService;
import com.hethongdata.taichinh.support.TestJwt;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.*;
import com.hethongdata.taichinh.config.OpenApiConfiguration;
import com.hethongdata.taichinh.scheduler.SchedulerControls;
import com.hethongdata.taichinh.security.SecurityConfiguration;
import com.hethongdata.taichinh.controller.admin.AdminConsoleController;
import com.hethongdata.taichinh.controller.admin.AdminRecordsController;
import com.hethongdata.taichinh.controller.admin.CatalogAdminController;
import com.hethongdata.taichinh.service.ingestion.IngestionJobCatalogService;
import com.hethongdata.taichinh.service.llm.LlmPromptCatalog;
import com.hethongdata.taichinh.service.llm.NewsLlmService;
import com.hethongdata.taichinh.service.master.MasterDataCatalogService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = AdminConsoleHttpTests.Config.class, properties = TestJwt.PROPERTY)
@AutoConfigureMockMvc
class AdminConsoleHttpTests {
    @MockitoBean StringRedisTemplate redis;
    @MockitoBean com.hethongdata.taichinh.service.user.LocalAiPublicationService publications;

    private static final String OPERATOR = "Bearer " + TestJwt.admin();

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = DataSourceAutoConfiguration.class)
    @Import({SecurityConfiguration.class, OpenApiConfiguration.class,
        com.hethongdata.taichinh.controller.admin.ValidationAdminController.class,
        AdminConsoleController.class, AdminRecordsController.class, AdminCommandEvents.class, CatalogAdminController.class, AdminRuntimeService.class, SchedulerControls.class,
        com.hethongdata.taichinh.controller.admin.LocalAiAdminController.class, AuthController.class, AccountSecurityService.class, ApiExceptionHandler.class})
    static class Config {}

    @Autowired MockMvc mvc;
    @Autowired com.hethongdata.taichinh.jwt.JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @MockitoBean RoleJpaRepository roles;
    @MockitoBean AccountJpaRepository accounts;
    @MockitoBean AdminChangeLog changes;
    @MockitoBean AdminConsoleReadService reads;
    @MockitoBean com.hethongdata.taichinh.service.validation.ValidationJobService validationJobs;
    @MockitoBean com.hethongdata.taichinh.service.validation.ValidationRuleCatalogService ruleCatalog;
    @MockitoBean com.hethongdata.taichinh.service.validation.DataVersionLifecycleService lifecycle;
    @MockitoBean AdminCommandService commands;
    @MockitoBean NewsLlmService news;
    @MockitoBean IngestionJobCatalogService jobs;
    @MockitoBean MasterDataCatalogService master;
    @MockitoBean LlmPromptCatalog prompts;
    @MockitoBean HashOperations<String, String, String> schedulerSettings;

    @BeforeEach
    void schedulerStore() {
        when(redis.<String, String>opsForHash()).thenReturn(schedulerSettings);
        TestJwt.accounts(accounts);
    }

    @Test
    void recordLookupRequiresAdmin() throws Exception {
        String path = "/api/admin/records/market-prices?size=500";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("Authorization", "Bearer " + TestJwt.accessToken("viewer", "USER")))
                .andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", OPERATOR)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/console/data/market_prices").header("Authorization", OPERATOR))
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyAdminCanRestoreAnExistingLocalForecast() throws Exception {
        var key = UUID.randomUUID();
        var list = "/api/admin/local-ai/publications";
        var url = "/api/admin/local-ai/market-suite/research-v1/prediction/VNM/visibility?exchange=HOSE";
        mvc.perform(get(list)).andExpect(status().isUnauthorized());
        mvc.perform(get(list).header("Authorization", OPERATOR)).andExpect(status().isOk());
        var body = "{\"visible\":true}";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url)
                .header("Authorization", "Bearer " + TestJwt.accessToken("viewer", "USER"))
                .contentType("application/json").content(body)).andExpect(status().isForbidden());
        when(publications.security("VNM", "HOSE")).thenReturn(key);
        when(publications.visible(key,"research-v1")).thenReturn(false,true);
        when(publications.restore(key,"research-v1","operator")).thenReturn(true);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url)
                .header("Authorization", OPERATOR).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.visible").value(true));
        verify(changes).record("LOCAL_AI_VISIBILITY", "local-ai:research-v1:VNM", "Local AI publication changed",
                Map.of("visible", false), Map.of("visible", true));
    }

    @Test
    void localAiRequiresAdminAndAReason() throws Exception {
        mvc.perform(get("/api/admin/local-ai/jobs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/local-ai/market-suite/calls")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/local-ai/market-suite/calls?size=501").header("Authorization", OPERATOR))
            .andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/admin/local-ai/auto")
                .header("Authorization", OPERATOR).contentType("application/json")
                .content("{\"enabled\":true,\"mode\":\"ranking\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/admin/local-ai/pipeline").header("Authorization", OPERATOR)
                .contentType("application/json").content("{\"reason\":\"\"}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void runtimeAndDocumentationUseSecurityAndTypedContracts() throws Exception {
        var runtime = "/api/admin/console/runtime";
        mvc.perform(get(runtime).header("Authorization", "Bearer " + TestJwt.accessToken("auditor", "AUDITOR")))
                .andExpect(status().isForbidden());

        when(reads.databaseUp()).thenReturn(true);
        when(commands.workerEnabled()).thenReturn(true);
        mvc.perform(get(runtime).header("Authorization", OPERATOR)).andExpect(status().isOk())
                .andExpect(jsonPath("$.database").value("UP")).andExpect(jsonPath("$.timezone").value("Asia/Ho_Chi_Minh"))
                .andExpect(jsonPath("$.schedulers.ingestion.intervalMs").value(60000))
                .andExpect(jsonPath("$.adminWorkers.commandsEnabled").value(true));

        mvc.perform(get("/admin-api-docs/index.html")).andExpect(status().isOk());
        mvc.perform(get("/webjars/swagger-ui/5.34.0/swagger-ui-bundle.js")).andExpect(status().isOk());
        var docs = "/v3/api-docs/admin";
        mvc.perform(get(docs)).andExpect(status().isUnauthorized());
        mvc.perform(get(docs).header("Authorization", OPERATOR)).andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.adminBearer.scheme").value("bearer"))
                .andExpect(jsonPath("$.paths['" + runtime + "'].get.responses.200").exists())
                .andExpect(jsonPath("$.paths['/api/admin/console/catalog']").doesNotExist());
    }

    @Test
    void onlyAdminCanToggleKnownSchedulersAndReloadTheirState() throws Exception {
        String runtime = "/api/admin/console/runtime";
        String scheduler = runtime + "/schedulers/ingestion";
        mvc.perform(patch(scheduler).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(patch(scheduler).header("Authorization", "Bearer " + TestJwt.accessToken("user", "USER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isForbidden());
        mvc.perform(patch(scheduler).header("Authorization", OPERATOR)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch(runtime + "/schedulers/commands").header("Authorization", OPERATOR)
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isNotFound());
        mvc.perform(patch(scheduler).header("Authorization", OPERATOR)
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
        verify(schedulerSettings).put("financial:schedulers:enabled", "ingestion", "true");
        verify(changes).record("SCHEDULER_SET", "scheduler:ingestion", "Scheduler switch changed",
                Map.of("enabled", false), Map.of("enabled", true));
        when(schedulerSettings.entries("financial:schedulers:enabled")).thenReturn(Map.of("ingestion", "true"));
        mvc.perform(get(runtime).header("Authorization", OPERATOR)).andExpect(status().isOk())
                .andExpect(jsonPath("$.schedulers.ingestion.enabled").value(true))
                .andExpect(jsonPath("$.schedulers.macro.enabled").value(false));

        mvc.perform(patch(scheduler).header("Authorization", OPERATOR)
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        verify(schedulerSettings).put("financial:schedulers:enabled", "ingestion", "false");
    }

    @Test
    void writingCatalogRequiresAdmin() throws Exception {
        var path = "/api/admin/catalog/ingestion-jobs/retry-budget";
        when(jobs.initializeRetryBudgets()).thenReturn(2);
        mvc.perform(post(path)).andExpect(status().isUnauthorized());
        mvc.perform(post(path).header("Authorization", OPERATOR))
                .andExpect(status().isOk()).andExpect(jsonPath("$.count").value(2));
        verify(jobs).initializeRetryBudgets();
    }

    @Test
    void typedAdminApisPreserveExistingJsonFields() throws Exception {
        var base = "/api/admin/console";
        var id = UUID.randomUUID();
        var key = UUID.randomUUID();
        var job = UUID.randomUUID();
        var now = Instant.parse("2026-11-21T10:00:00Z");
        var input = JsonNodeFactory.instance.objectNode().put("jobId",job.toString());
        var command = new CommandResponse(id, key, "RUN_JOB", "job:" + job, "Keep contract", "operator",
                "QUEUED", input, null, null, null, null, now, null, null, null);
        when(commands.submit(any(CommandRequest.class))).thenReturn(command);
        when(commands.find(id)).thenReturn(command);
        mvc.perform(post(base + "/commands").header("Authorization", OPERATOR).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"idempotencyKey":"%s","action":"RUN_JOB","reason":"Keep contract","input":{"jobId":"%s"}}
                    """.formatted(key, job)))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.idempotency_key").value(key.toString()))
                .andExpect(jsonPath("$.request_json.jobId").value(job.toString()))
                .andExpect(jsonPath("$.created_at").value(now.toString()));
        verify(commands).submit(new CommandRequest(key,"RUN_JOB","Keep contract",input));
        mvc.perform(get(base + "/commands/" + id).header("Authorization", OPERATOR))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.progress_json").isEmpty());

        var summary = new Summary(List.of(new JobCount(true,2)), List.of(new StatusCount("QUEUED",1)),
                List.of(), List.of(new VersionCount("MARKET_PRICE","ACTIVE",3)),
                List.of(new ValidationCount("RAW","FAIL",4)));
        when(reads.summary()).thenReturn(summary);
        mvc.perform(get(base + "/summary").header("Authorization", OPERATOR)).andExpect(status().isOk())
                .andExpect(jsonPath("$.jobs[0].is_active").value(true))
                .andExpect(jsonPath("$.commands[0].count").value(1))
                .andExpect(jsonPath("$.versions[0].data_domain").value("MARKET_PRICE"))
                .andExpect(jsonPath("$.validation[0].validation_target").value("RAW"))
                .andExpect(jsonPath("$.validation[0].result_status").value("FAIL"));

        var inspection = new RunInspection(input, input, List.of(), List.of(), List.of(), List.of(),
                new StorageOutcome("market_prices", id, "RUN-1", "ACTIVATED", 0, 14, 0, 0, 14L, "Skipped 14", "VNM", List.of(), 14, List.of(), java.util.Map.of()));
        when(reads.inspectRun(id)).thenReturn(inspection);
        mvc.perform(get(base + "/runs/" + id).header("Authorization", OPERATOR)).andExpect(status().isOk())
                .andExpect(jsonPath("$.storageOutcome.outputTable").value("market_prices"))
                .andExpect(jsonPath("$.storageOutcome.skippedCount").value(14));

    }

    @Test
    void notesUseTheSignedUserId() throws Exception {
        var id = UUID.randomUUID();
        when(reads.reviewIssue(id, "Checked provider", TestJwt.USER_ID)).thenReturn(new ReviewReceipt(id, id, false));
        mvc.perform(post("/api/admin/console/issues/" + id + "/reviews").header("Authorization", OPERATOR)
                .contentType(MediaType.APPLICATION_JSON).content("""
                    {"reason":"Checked provider"}
                    """)).andExpect(status().isOk()).andExpect(jsonPath("$.validationStatusChanged").value(false));
        verify(reads).reviewIssue(id, "Checked provider", TestJwt.USER_ID);
    }

    @Test
    void logoutRevokesOnlyThePresentedTokenAndNextLoginGetsANewDayLongToken() throws Exception {
        fixture("operator", "ADMIN", "ACTIVE");
        fixture("viewer", "USER", "ACTIVE");
        var keys = new java.util.HashSet<String>();
        @SuppressWarnings("unchecked")
        var values = (org.springframework.data.redis.core.ValueOperations<String, String>) mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(redis.hasKey(any(String.class))).thenAnswer(call -> keys.contains(call.<String>getArgument(0)));
        org.mockito.Mockito.doAnswer(call -> {
            keys.add(call.getArgument(0));
            return null;
        }).when(values).set(any(String.class), any(String.class), any(java.time.Duration.class));

        var route = "/api/admin/console/runtime";
        var logout = "/api/auth/logout";
        var first = json.readTree(login("operator", "correct-password").andReturn().getResponse().getContentAsString());
        var bearer = "Bearer " + first.path("accessToken").asText();
        var jwt = com.nimbusds.jwt.SignedJWT.parse(first.path("accessToken").asText()).getJWTClaimsSet();
        org.assertj.core.api.Assertions.assertThat(java.time.Duration.between(
                jwt.getIssueTime().toInstant(), jwt.getExpirationTime().toInstant())).isEqualTo(java.time.Duration.ofDays(1));
        org.assertj.core.api.Assertions.assertThat(Instant.parse(first.path("expiresAt").asText()))
                .isEqualTo(jwt.getExpirationTime().toInstant());

        mvc.perform(post(logout)).andExpect(status().isUnauthorized());
        mvc.perform(get(route).header("Authorization", bearer)).andExpect(status().isOk());
        mvc.perform(post(logout).header("Authorization", bearer)).andExpect(status().isNoContent());
        mvc.perform(get(route).header("Authorization", bearer)).andExpect(status().isUnauthorized());
        mvc.perform(post(logout).header("Authorization", bearer)).andExpect(status().isUnauthorized());

        var second = json.readTree(login("operator", "correct-password").andReturn().getResponse().getContentAsString());
        org.assertj.core.api.Assertions.assertThat(second.path("accessToken").asText()).isNotEqualTo(first.path("accessToken").asText());
        mvc.perform(get(route).header("Authorization", "Bearer " + second.path("accessToken").asText()))
                .andExpect(status().isOk());
        var viewer = json.readTree(login("viewer", "correct-password").andReturn().getResponse().getContentAsString());
        mvc.perform(post(logout).header("Authorization", "Bearer " + viewer.path("accessToken").asText()))
                .andExpect(status().isNoContent());
    }

    @Test
    void authenticationFailsClosedWhenRevocationStorageIsUnavailable() throws Exception {
        when(redis.hasKey(any(String.class))).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("fixture unavailable"));
        mvc.perform(get("/api/admin/console/runtime").header("Authorization", OPERATOR))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void loginIssuesJwtFromDatabaseRoleAndRejectsInvalidAndOldCredentials() throws Exception {
        fixture("operator", "ADMIN", "ACTIVE");
        fixture("viewer", "USER", "ACTIVE");
        fixture("locked", "ADMIN", "LOCKED");

        var route = "/api/admin/console/runtime";
        var access = login("operator", "correct-password")
                .andExpect(status().isOk()).andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.authenticated").value(true))
                .andExpect(jsonPath("$.user.username").value("operator"))
                .andExpect(jsonPath("$.user.email").value("operator@example.test"))
                .andExpect(jsonPath("$.user.authorities[0]").value("ROLE_ADMIN"))
                .andReturn().getResponse();
        var jwt = json.readTree(access.getContentAsString()).path("accessToken").asText();
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + jwt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("operator"))
                .andExpect(jsonPath("$.email").value("operator@example.test"))
                .andExpect(jsonPath("$.authorities[0]").value("ROLE_ADMIN"));
        mvc.perform(get(route).header("Authorization", "Bearer old-configured-admin-bearer-token"))
                .andExpect(status().isUnauthorized());
        login("operator", "wrong-password").andExpect(status().isUnauthorized());
        login("missing", "wrong-password").andExpect(status().isUnauthorized());
        login("locked", "correct-password").andExpect(status().isUnauthorized());
        var duplicate = accounts.findTop2ByUsername("operator").getFirst();
        when(accounts.findTop2ByUsername("operator")).thenReturn(List.of(duplicate, duplicate));
        login("operator", "correct-password").andExpect(status().isUnauthorized());

        var viewer = login("viewer", "correct-password").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.authorities[0]").value("ROLE_USER")).andReturn().getResponse();
        var viewerToken = json.readTree(viewer.getContentAsString()).path("accessToken").asText();
        mvc.perform(get(route).header("Authorization", "Bearer " + viewerToken)).andExpect(status().isForbidden());
    }

    @Test
    void versionReviewUsesProfileIdFromLoginWithOneAccountLookupPerRequest() throws Exception {
        fixture("operator", "ADMIN", "ACTIVE");
        var userId = accounts.findTop2ByUsername("operator").getFirst().getUserId();
        var response = login("operator", "correct-password").andExpect(status().isOk()).andReturn().getResponse();
        var token = json.readTree(response.getContentAsString()).path("accessToken").asText();
        org.mockito.Mockito.clearInvocations(accounts);
        var id = UUID.randomUUID();
        var path = "/api/admin/validation/data-versions/" + id + "/review";
        var body = """
                {"accept":true,"reason":"Checked source"}
                """;
        mvc.perform(post(path).header("Authorization", "Bearer " + TestJwt.accessToken("viewer", "USER"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        when(lifecycle.reviewSourceConflict(id, userId, true, "Checked source"))
                .thenReturn(mock(com.hethongdata.taichinh.entity.validation.DataVersionEntity.class));
        mvc.perform(post(path).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        verify(lifecycle).reviewSourceConflict(id, userId, true, "Checked source");
        verify(accounts).findByUserId(userId);
        verify(accounts).findByUserId(org.mockito.ArgumentMatchers.argThat(other -> !userId.equals(other)));
        org.mockito.Mockito.verifyNoMoreInteractions(accounts);
    }

    @Test
    void registrationSignsTheCreatedProfileId() throws Exception {
        when(roles.findUserRole()).thenReturn(java.util.Optional.of(mock(RoleEntity.class)));
        var response = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"username":"new-user","password":"test-password"}
                        """)).andExpect(status().isCreated()).andReturn().getResponse();
        var jwt = tokens.decode(json.readTree(response.getContentAsString()).path("accessToken").asText());
        var profileId = UUID.fromString(jwt.getClaimAsString("userId"));
        verify(accounts).insertUserProfile(profileId, "new-user");
        var saved = org.mockito.ArgumentCaptor.forClass(AccountEntity.class);
        verify(accounts).save(saved.capture());
        org.assertj.core.api.Assertions.assertThat(profileId)
                .isEqualTo(saved.getValue().getUserId()).isNotEqualTo(saved.getValue().getId());
    }

    @Test
    void loginRejectsAccountWithoutProfile() throws Exception {
        fixture("unlinked", "ADMIN", "ACTIVE");
        var unlinked = accounts.findTop2ByUsername("unlinked").getFirst();
        when(unlinked.getUserId()).thenReturn(null);
        login("unlinked", "correct-password").andExpect(status().isUnauthorized());
    }

    private void fixture(String username, String role, String status) {
        var account = mock(AccountEntity.class);
        var roles = mock(RoleEntity.class);
        when(account.getUsername()).thenReturn(username);
        when(account.getId()).thenReturn(UUID.randomUUID());
        var userId = UUID.randomUUID();
        when(account.getUserId()).thenReturn(userId);
        org.mockito.Mockito.doReturn(java.util.Optional.of(account)).when(accounts).findByUserId(userId);
        when(account.getEmail()).thenReturn(username + "@example.test");
        when(account.getPasswordHash()).thenReturn(passwords.encode("correct-password"));
        when(account.getStatus()).thenReturn(status);
        when(account.getRole()).thenReturn(roles);
        when(roles.getCode()).thenReturn(role);
        when(accounts.findTop2ByUsername(username)).thenReturn(List.of(account));
    }

    private org.springframework.test.web.servlet.ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(new com.hethongdata.taichinh.dto.auth.AuthDtos.LoginRequest(username, password))));
    }

    @Test
    void historyRoutesBindTheirOwnFiltersAndRequireAdmin() throws Exception {
        var id = UUID.randomUUID();
        when(commands.commandHistory(0, 1, id, "RUNNING", "")).thenReturn(new HistoryPage<>(List.of(
                new CommandSummary(id, "RUN_JOB", "RUNNING", java.time.Instant.now(), "review", "admin", null)), 1));
        when(reads.runHistory(1, 500, id, "", "VNM")).thenReturn(new HistoryPage<>(List.of(), 500));
        when(validationJobs.resultHistory(0, 10, id, id, "FAIL", "RAW", "ERROR", "OPEN", ""))
                .thenReturn(new HistoryPage<>(List.of(), 0));
        when(lifecycle.versionHistory(0, 10, null, id, "", "MARKET_PRICE", ""))
                .thenReturn(new HistoryPage<>(List.of(), 0));
        when(ruleCatalog.ruleHistory(0, 10, false, "", "", "")).thenReturn(new HistoryPage<>(List.of(), 0));
        for (String path : List.of("/console/commands?size=1&id=" + id + "&status=RUNNING",
                "/console/runs?page=1&size=500&ingestionJobId=" + id + "&search=VNM",
                "/validation/results/history?runId=" + id + "&rawPayloadId=" + id
                        + "&status=FAIL&validationTarget=RAW&severity=ERROR&handlingStatus=OPEN",
                "/validation/data-versions/history?runId=" + id + "&dataDomain=MARKET_PRICE",
                "/validation/rules/history?active=false")) {
            mvc.perform(get("/api/admin" + path)).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/admin" + path).header("Authorization", OPERATOR))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.content").isArray())
                    .andExpect(jsonPath("$.totalElements").isNumber());
        }
    }
}
