package com.hethongdata.taichinh.service.admin;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hethongdata.taichinh.controller.admin.AdminConsoleController;
import com.hethongdata.taichinh.security.AccountSecurityService;
import com.hethongdata.taichinh.service.llm.NewsLlmService;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AdminCommandEventsTests {
    @Test
    void streamsOnlyTheChangedCommandId() throws Exception {
        var accounts = mock(AccountSecurityService.class);
        var token = Jwt.withTokenValue("fixture").header("alg", "none").subject("operator")
                .expiresAt(Instant.now().plusSeconds(600)).build();
        when(accounts.currentAuthentication(token)).thenReturn(
                new JwtAuthenticationToken(token, AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(accounts.currentAuthentication(token));
        var events = new AdminCommandEvents(accounts);
        try {
            var controller = new AdminConsoleController(mock(AdminConsoleReadService.class),
                    mock(AdminCommandService.class), mock(AdminRuntimeService.class),
                    mock(NewsLlmService.class), events);
            var mvc = MockMvcBuilders.standaloneSetup(controller)
                    .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
            var response = mvc.perform(get("/api/admin/console/commands/events")
                            .accept(MediaType.TEXT_EVENT_STREAM))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                    .andExpect(request().asyncStarted())
                    .andReturn().getResponse();

            UUID updated = UUID.randomUUID();
            events.changed(updated);
            await().atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                    assertThat(response.getContentAsString())
                            .contains("event:command-changed\ndata:" + updated + "\n\n"));

            // The account database is down: the stream ends instead of trusting the old check.
            when(accounts.currentAuthentication(token)).thenThrow(new IllegalStateException("fixture"));
            events.heartbeat();
            await().atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                    assertThat((java.util.Map<?, ?>) ReflectionTestUtils.getField(events, "subscribers")).isEmpty());
            assertThat(response.getContentAsString()).doesNotContain("heartbeat");
        } finally {
            events.stop();
            SecurityContextHolder.clearContext();
        }
    }
}
