package com.hethongdata.taichinh.service.admin;

import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.DatasetFilters;
import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import com.hethongdata.taichinh.repository.jpa.account.AccountJpaRepository;
import com.hethongdata.taichinh.repository.jpa.validation.ValidationResultJpaRepository;
import com.hethongdata.taichinh.repository.jpa.admin.AdminConsoleQueryRepository;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

class AdminConsoleSafetyTests {
  static DatasetFilters filters(String id, String symbol, Boolean active, String domain, String severity) {
    return new DatasetFilters(id, null, null, null, null, null, null, active,
        null, null, null, null, null, null, null, symbol,
        null, null, null, domain, null, severity, null, null, null, null);
  }

  static final DatasetFilters EMPTY = filters(null, null, null, null, null);

  @Test void rejectsUnknownColumnsAndLongValuesBeforeQueryingRows() {
    var db = mock(jakarta.persistence.EntityManager.class);
    var repo = new AdminConsoleQueryRepository(db);
    var columns = List.of("id", "severity");
    var filters = filters(null, "FPT", null, null, null);
    assertThatThrownBy(() -> repo.browse("validation_rules", columns, columns, List.of(),
        0, 25, null, null, null, filters)).isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("symbol");
    var tooLong = filters(null, null, null, null, "x".repeat(201));
    assertThatThrownBy(() -> repo.browse("validation_rules", columns, columns, List.of(),
        0, 25, null, null, null, tooLong)).isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("200");
    org.mockito.Mockito.verifyNoInteractions(db);
  }

  @Test void deniesNonAllowlistedIdentifiersBeforeOpeningDatabase() {
    var service=new AdminConsoleReadService(mock(AdminConsoleQueryRepository.class),mock(ValidationResultJpaRepository.class),mock(AccountJpaRepository.class),new ObjectMapper());
    for(String table:java.util.List.of("accounts","system_settings","market_prices;drop table companies","public.market_prices"))
      assertThatThrownBy(()->service.browse(table,0,25,null,null,null,EMPTY, false)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(()->service.browse("market_prices",-1,25,null,null,null,EMPTY, false)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(()->service.browse("market_prices",0,501,null,null,null,EMPTY, false)).isInstanceOf(IllegalArgumentException.class);
  }
  @Test void redactsNestedCredentialsAndPreservesFinancialDecimalText() throws Exception {
    var json=new ObjectMapper().enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    var value=AdminConsoleReadService.safe(json.readTree("""
      {"price":12345678901234567890.125,"metadata":{"apiKey":"private","url":"https://example.org?token=private"},"error":"Bearer hidden"}
      """));
    assertThat(value.path("price").isTextual()).isTrue();
    assertThat(value.path("price").asText()).isEqualTo("12345678901234567890.125");
    assertThat(value.path("metadata").path("apiKey").asText()).isEqualTo("[redacted]");
    assertThat(value.toString()).doesNotContain("private","hidden");
  }

  @Test void inspectRunResolvesLinkedSourceBuildAndSkippedOutcome() {
    var repo = mock(AdminConsoleQueryRepository.class);
    var service = new AdminConsoleReadService(repo, mock(ValidationResultJpaRepository.class), mock(AccountJpaRepository.class), new ObjectMapper());
    UUID sourceId = UUID.randomUUID(), buildId = UUID.randomUUID(), versionId = UUID.randomUUID(), rawId = UUID.randomUUID();
    when(repo.findRunDetailJson(buildId)).thenReturn(Optional.of("""
      {"id":"%s","status":"SUCCESS","fetchedCount":14,"insertedCount":0,"updatedCount":0,"skippedCount":14,"metadata":{"workflow":"MARKET_PRICE_BUILD","sourceVersionId":"%s","skipped":14}}
      """.formatted(buildId, versionId)));
    when(repo.findVersionJsonById(versionId)).thenReturn(Optional.of("""
      {"id":"%s","dataDomain":"MARKET_PRICE","versionCode":"RUN-1","status":"ACTIVATED","ingestionRunId":"%s"}
      """.formatted(versionId, sourceId)));
    when(repo.findRunDetailJson(sourceId)).thenReturn(Optional.of("""
      {"id":"%s","dataSourceId":1,"status":"SUCCESS","requestQueryParams":{"symbol":"VNM","operation":"OHLCV","startDate":"2026-11-08","endDate":"2026-11-29"}}
      """.formatted(sourceId)));
    when(repo.findRawPayloadMetaJsons(sourceId)).thenReturn(List.of("""
      {"id":"%s","entityType":"OHLCV","sourceSymbol":"VNM","dataSourceId":1}
      """.formatted(rawId)));
    when(repo.findValidationResultJsons(sourceId)).thenReturn(List.of("""
      {"id":"%s","ruleCode":"DATA_COUNT_MATCH","status":"PASS"}
      """.formatted(UUID.randomUUID())));
    when(repo.findVersionJsonsByRun(sourceId)).thenReturn(List.of("""
      {"id":"%s","dataDomain":"MARKET_PRICE","versionCode":"RUN-1","status":"ACTIVATED","ingestionRunId":"%s"}
      """.formatted(versionId, sourceId)));
    when(repo.findBuildRunDetailJsons(versionId)).thenReturn(List.of());
    when(repo.queryStorageOutcome("market_prices", versionId, List.of(rawId), "VNM", 1L, "OHLCV", "2026-11-08", "2026-11-29"))
        .thenReturn(new AdminConsoleQueryRepository.StorageQueryOutcome(0, List.of(), 14, List.of("{\"symbol\":\"VNM\",\"close_price\":\"65000\"}"), Map.of("security_id", "sec-1")));

    var inspected = service.inspectRun(buildId);
    assertThat(inspected.sourceRun().path("id").asText()).isEqualTo(sourceId.toString());
    assertThat(inspected.validationResults()).hasSize(1);
    assertThat(inspected.storageOutcome().versionWrittenCount()).isZero();
    assertThat(inspected.storageOutcome().skippedCount()).isEqualTo(14);
    assertThat(inspected.storageOutcome().existingCount()).isEqualTo(14);
    assertThat(inspected.storageOutcome().skipReason()).isNull();
    assertThat(inspected.clickedRun().path("skippedCount").isIntegralNumber()).isTrue();
  }

  @Test void validationRulesBrowseAcceptsExactFiltersForDomainSeverityAndActiveFlag() {
    var repo = mock(AdminConsoleQueryRepository.class);
    var service = new AdminConsoleReadService(repo, mock(ValidationResultJpaRepository.class), mock(AccountJpaRepository.class), new ObjectMapper());
    when(repo.columns("validation_rules")).thenReturn(List.of("id", "code", "name", "data_domain", "severity", "is_active", "created_at", "updated_at"));
    when(repo.searchableColumns(org.mockito.ArgumentMatchers.eq("validation_rules"), org.mockito.ArgumentMatchers.anyList()))
        .thenReturn(List.of("code", "name", "data_domain", "severity"));
    var filter = filters(null, null, true, "MARKET_PRICE", "ERROR");
    when(repo.browse(
        org.mockito.ArgumentMatchers.eq("validation_rules"),
        org.mockito.ArgumentMatchers.anyList(),
        org.mockito.ArgumentMatchers.anyList(),
        org.mockito.ArgumentMatchers.anyList(),
        org.mockito.ArgumentMatchers.eq(0),
        org.mockito.ArgumentMatchers.eq(50),
        org.mockito.ArgumentMatchers.isNull(),
        org.mockito.ArgumentMatchers.isNull(),
        org.mockito.ArgumentMatchers.isNull(),
        org.mockito.ArgumentMatchers.eq(filter)))
        .thenReturn(new AdminConsoleQueryRepository.BrowseResult(List.of("{\"id\":1,\"code\":\"PRICE_OHLC_VALID\"}"), 1));

    var page = service.browse("validation_rules", 0, 50, null, null, null, filter, false);
    assertThat(page.get("total")).isEqualTo(1L);
    assertThat((List<?>) page.get("rows")).hasSize(1);
  }
}
