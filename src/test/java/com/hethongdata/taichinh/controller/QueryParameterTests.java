package com.hethongdata.taichinh.controller;

import com.hethongdata.taichinh.application.port.ExternalFinancialDataPort;
import com.hethongdata.taichinh.application.port.model.*;
import com.hethongdata.taichinh.config.QueryParameterConfig;
import com.hethongdata.taichinh.controller.admin.AdminRecordsController;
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
    private static final String DATA = "/api/admin/records/";
    private static final String FETCH = "/api/external-financial-data/fetch";
    private final AdminConsoleReadService reads = mock(AdminConsoleReadService.class);
    private final ExternalFinancialDataPort port = mock(ExternalFinancialDataPort.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new AdminRecordsController(reads),
            new ExternalFinancialDataController(port))
            .addInterceptors(new QueryParameterConfig())
            .setControllerAdvice(new ApiExceptionHandler()).build();

    @Test void typedFiltersAndPagination() throws Exception {
        UUID run = UUID.randomUUID();
        mvc.perform(get(DATA + "raw-payloads").param("size", "500").param("ingestion_run_id", run.toString())
                .param("data_source_id", "42")).andExpect(status().isOk());
        verify(reads).browseRawPayloads(0, 500, "", null, null, 42L, run);
    }

    @Test void singleRowPreservesStatusAndId() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(get(DATA + "admin-commands").param("size", "1").param("id", id.toString())
                .param("status", "QUEUED")).andExpect(status().isOk());
        verify(reads).browseAdminCommands(0, 1, "", id, null, null, "QUEUED");
    }

    @Test void noGenericTableLookup() throws Exception {
        mvc.perform(get(DATA + "accounts")).andExpect(status().isNotFound());
        mvc.perform(get(DATA + "financial-periods").param("severity", "ERROR")).andExpect(status().isBadRequest());
        verifyNoInteractions(reads);
    }

    @Test void invalidOrDuplicateInputsNeverReachService() throws Exception {
        for (String name : new String[]{"security_id", "data_source_id", "is_current", "symbl", "runId"})
            mvc.perform(get(DATA + "market-prices").param(name, "invalid")).andExpect(status().isBadRequest());
        mvc.perform(get(DATA + "admin-commands").param("id", "a", "b")).andExpect(status().isBadRequest());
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
