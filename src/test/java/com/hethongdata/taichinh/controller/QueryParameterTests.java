package com.hethongdata.taichinh.controller;

import com.hethongdata.taichinh.application.port.ExternalFinancialDataPort;
import com.hethongdata.taichinh.application.port.model.*;
import com.hethongdata.taichinh.config.QueryParameterConfig;
import com.hethongdata.taichinh.controller.admin.AdminConsoleController;
import com.hethongdata.taichinh.controller.exception.ApiExceptionHandler;
import com.hethongdata.taichinh.service.admin.AdminConsoleReadService;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class QueryParameterTests {
    private static final String DATA = "/api/admin/console/data/";
    private static final String FETCH = "/api/external-financial-data/fetch";
    private final AdminConsoleReadService reads = mock(AdminConsoleReadService.class);
    private final ExternalFinancialDataPort port = mock(ExternalFinancialDataPort.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new AdminConsoleController(reads, null, null, null, null),
            new ExternalFinancialDataController(port))
            .addInterceptors(new QueryParameterConfig())
            .setControllerAdvice(new ApiExceptionHandler()).build();

    @Test void typedFiltersAndPagination() throws Exception {
        UUID run = UUID.randomUUID();
        mvc.perform(get(DATA + "raw_payloads").param("size", "500").param("runId", run.toString())
                .param("data_source_id", "42")).andExpect(status().isOk());
        verify(reads).browse(eq("raw_payloads"), eq(0), eq(500), isNull(), eq(run), isNull(),
                argThat(f -> Long.valueOf(42).equals(f.dataSourceId()) && f.isActive() == null), eq(false));
    }

    @Test void singleRowPreservesStatusAndId() throws Exception {
        String id = UUID.randomUUID().toString();
        mvc.perform(get(DATA + "admin_commands").param("size", "1").param("id", id)
                .param("status", "QUEUED").param("rowOnly", "true")).andExpect(status().isOk());
        verify(reads).browse(eq("admin_commands"), eq(0), eq(1), isNull(), isNull(), eq("QUEUED"),
                argThat(f -> id.equals(f.id())), eq(true));
    }

    @Test void invalidOrDuplicateInputsNeverReachService() throws Exception {
        for (String name : new String[]{"security_id", "data_source_id", "is_current", "symbl", "runId"})
            mvc.perform(get(DATA + "market_prices").param(name, "invalid")).andExpect(status().isBadRequest());
        mvc.perform(get(DATA + "admin_commands").param("id", "a", "b")).andExpect(status().isBadRequest());
        verifyNoInteractions(reads);
    }

    @Test void forwardOnlyDeclaredOptions() throws Exception {
        when(port.fetch(any())).thenReturn(new ExternalFetchResponse(ExternalOperation.FINANCIAL_STATEMENT,
                "vndirect", URI.create("https://example.invalid"), 200, "application/json", Map.of(), "{}", Instant.now()));
        mvc.perform(get(FETCH).param("operation", "FINANCIAL_STATEMENT").param("provider", "vndirect")
                .param("symbol", "FPT").param("statement", "balance_sheet").param("fiscal_date", "2025-12-31"))
                .andExpect(status().isOk());
        verify(port).fetch(argThat(r -> r.parameters().equals(
                Map.of("statement", "balance_sheet", "fiscal_date", "2025-12-31"))));
    }

    @Test void unsupportedOptionsDoNotReachProvider() throws Exception {
        for (String name : new String[]{"typo", "limit", "fiscal_date"})
            mvc.perform(get(FETCH).param("operation", "HEALTH").param(name, "10")).andExpect(status().isBadRequest());
        verifyNoInteractions(port);
    }
}
