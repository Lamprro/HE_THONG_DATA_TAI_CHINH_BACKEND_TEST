package com.hethongdata.taichinh.service.admin;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hethongdata.taichinh.controller.admin.AdminConsoleController;
import com.hethongdata.taichinh.service.llm.NewsLlmService;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AdminCommandEventsTests {
    @Test
    void streamsOnlyTheChangedCommandId() throws Exception {
        var events = new AdminCommandEvents();
        try {
            var controller = new AdminConsoleController(mock(AdminConsoleReadService.class),
                    mock(AdminCommandService.class), mock(AdminRuntimeService.class),
                    mock(NewsLlmService.class), events);
            var mvc = MockMvcBuilders.standaloneSetup(controller).build();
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
        } finally {
            events.stop();
        }
    }
}
