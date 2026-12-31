package com.hethongdata.taichinh.service.user;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hethongdata.taichinh.repository.jpa.ingestion.IngestionJobJpaRepository;
import com.hethongdata.taichinh.service.financial.FinancialStatementBuildService;
import com.hethongdata.taichinh.service.financial.HistoricalFinancialMetricService;
import com.hethongdata.taichinh.service.ingestion.ChecksumService;
import com.hethongdata.taichinh.support.TestDatabaseConfig;
import com.hethongdata.taichinh.support.TestJwt;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.stream.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** The deployed read API over real HTTP, PostgreSQL and Redis. Every fixture row carries a unique prefix. */
@EnabledIfEnvironmentVariable(named = "DATA_ENRICHMENT_TEST_DB", matches = "1")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {TestJwt.PROPERTY, "server.shutdown=immediate"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
class ReadSideHttpIsolatedIntegrationTests {
  private static final String PREFIX = "Z" + UUID.randomUUID().toString().substring(0, 5).toUpperCase(Locale.ROOT);
  private static final long VNDIRECT = 11, CAFEF = 12;
  private static final String GUEST = "financial:watchlist:guest:";

  @DynamicPropertySource
  static void isolated(DynamicPropertyRegistry registry) throws Exception {
    TestDatabaseConfig.register(registry);
  }

  @LocalServerPort int port;
  @Autowired JdbcTemplate db;
  @Autowired StringRedisTemplate redis;
  @Autowired com.hethongdata.taichinh.service.admin.AdminCommandEvents events;
  @Autowired ObjectMapper json;
  @Autowired ChecksumService hashes;
  @Autowired IngestionJobJpaRepository jobs;
  @Autowired FinancialStatementBuildService statementBuilds;
  @Autowired HistoricalFinancialMetricService ratios;
  @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping routes;
  final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
  final List<UUID> runs = new ArrayList<>();

  // ---- fixtures ----
  private record Listing(UUID company, UUID id, String symbol, String exchange) {}

  private Listing listing(String suffix, String exchange, String legalName, String industry) {
    UUID company = UUID.randomUUID(), id = UUID.randomUUID();
    String symbol = PREFIX + suffix;
    db.update("insert into companies(id,company_code,legal_name,short_name,industry_name) values (?,?,?,?,?)",
        company, symbol + "_" + exchange, legalName, PREFIX, industry);
    db.update("insert into securities(id,company_id,symbol,exchange) values (?,?,?,?)", id, company, symbol, exchange);
    return new Listing(company, id, symbol, exchange);
  }

  private Listing listing(String suffix) {
    return listing(suffix, "HOSE", PREFIX + " Company " + suffix, "Fixture industry");
  }

  /** One raw payload and its batch version, as left behind by ingestion and validation. */
  private UUID[] batch(String domain, String entity, String status, long source, Listing owner, JsonNode payload) {
    UUID run = UUID.randomUUID(), raw = UUID.randomUUID(), version = UUID.randomUUID();
    runs.add(run);
    String checksum = hashes.sha256(payload.toString());
    db.update("insert into ingestion_runs(id,data_source_id,trigger_type,status) values (?,?,'MANUAL','SUCCESS')", run, source);
    db.update("insert into raw_payloads(id,ingestion_run_id,data_source_id,entity_type,source_symbol,security_id,payload,checksum_sha256,source_url) "
            + "values (?,?,?,?,?,?,cast(? as jsonb),?,'https://example.org/report')",
        raw, run, source, entity, owner == null ? null : owner.symbol(), owner == null ? null : owner.id(), payload.toString(), checksum);
    db.update("insert into data_versions(id,data_domain,version_code,status,ingestion_run_id,checksum_sha256) values (?,?,?,?,?,?)",
        version, domain, PREFIX + version, status, run, checksum);
    return new UUID[] {raw, version};
  }

  private UUID activated(String domain) {
    return batch(domain, domain, "ACTIVATED", VNDIRECT, null, json.createObjectNode())[1];
  }

  /** Publishes one statement through the production build workflow and returns {raw, version}. */
  private UUID[] report(Listing owner, long source, String dataset, String period, Long scale, String basis, Map<String, String> items) {
    String provider = source == VNDIRECT ? "vndirect" : "cafef";
    var body = json.createObjectNode().put("provider", provider).put("dataset", dataset).put("symbol", owner.symbol());
    var data = body.putArray("data");
    items.forEach((code, value) -> data.addObject().put("item_id", code).put("item", code).put(period, new BigDecimal(value)));
    if (scale != null) {
      var metadata = body.putObject("financial_metadata").put("schema_version", "financial.metadata.v1").put("provider", provider)
          .put("currency", "VND").put("unit_scale", scale).put("period_basis", basis);
      ObjectNode evidence = metadata.putObject("evidence");
      for (String field : List.of("currency", "unit_scale", "period_basis"))
        evidence.putArray(field).addObject().set("normalized", metadata.get(field));
    }
    var ids = batch("FINANCIAL_STATEMENT", "FINANCIAL_STATEMENT", "ACTIVE", source, owner, body);
    var job = jobs.findByCodeIgnoreCase("FINANCIAL_STATEMENT_BUILD").orElseThrow();
    var result = statementBuilds.executeVersion(job, ids[1], "MANUAL");
    runs.add(result.runId());
    assertThat(result.status()).as("statement build").isEqualTo("SUCCESS");
    return ids;
  }

  private UUID[] report(Listing owner, String dataset, String period, Map<String, String> items) {
    return report(owner, VNDIRECT, dataset, period, 1L, null, items);
  }

  private void calculate(Listing owner) {
    ratios.calculate(new HistoricalFinancialMetricService.Request(owner.symbol(), LocalDate.of(2026, 1, 1), LocalDate.of(2026, 9, 30)));
  }

  /** Removes children explicitly: foreign key checks would scan the full reference tables for every row. */
  @AfterAll void removeFixtures() throws Exception {
    String companies = "(select id from companies where company_code like '" + PREFIX + "%')";
    String securities = "(select id from securities where company_id in " + companies + ")";
    String batches = "(" + runs.stream().map(run -> "'" + run + "'").collect(Collectors.joining(",")) + ")";
    try (var connection = db.getDataSource().getConnection(); var sql = connection.createStatement()) {
      sql.execute("set session_replication_role = replica");
      for (String statement : List.of(
          "financial_metrics where company_id in " + companies,
          "financial_statement_items where financial_statement_id in (select id from financial_statements where company_id in " + companies + ")",
          "financial_statements where company_id in " + companies,
          "news_article_companies where company_id in " + companies,
          "news_articles where title like '" + PREFIX + "%'",
          "market_prices where security_id in " + securities,
          "security_foreign_observations where security_id in " + securities,
          "security_reference_observations where security_id in " + securities,
          "local_ai_public_forecasts where security_id in " + securities,
          "security_index_memberships where security_id in " + securities,
          "index_prices where market_index_id in (select id from market_indices where code like '" + PREFIX + "%')",
          "market_indices where code like '" + PREFIX + "%'",
          "macro_observations where macro_series_id in (select id from macro_series where code like '" + PREFIX + "%')",
          "macro_series where code like '" + PREFIX + "%'",
          "data_versions where version_code like '" + PREFIX + "%'",
          "raw_payloads where ingestion_run_id in " + batches,
          "ingestion_runs where id in " + batches,
          "securities where company_id in " + companies,
          "companies where company_code like '" + PREFIX + "%'",
          "user_watchlist_items where account_id in (select id from accounts where username like '" + PREFIX + "%')",
          "users where id in (select user_id from accounts where username like '" + PREFIX + "%')",
          "accounts where username like '" + PREFIX + "%'")) sql.execute("delete from " + statement);
      sql.execute("set session_replication_role = origin");
    }
  }

  // ---- HTTP ----
  private HttpResponse<String> send(String method, String path, String token, String cookie, String body) {
    try {
      var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(30))
          .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
      if (body != null) request.header("Content-Type", "application/json");
      if (token != null) request.header("Authorization", "Bearer " + token);
      if (cookie != null) request.header("Cookie", UserWatchlistService.GUEST_COOKIE_NAME + "=" + cookie);
      return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    } catch (Exception e) {
      throw new AssertionError(method + " " + path, e);
    }
  }

  private JsonNode parse(HttpResponse<String> response) {
    try { return json.readTree(response.body()); } catch (Exception e) { throw new AssertionError(response.body(), e); }
  }

  private JsonNode get(String path) {
    var response = send("GET", path, null, null, null);
    assertThat(response.statusCode()).as(path + " " + response.body()).isEqualTo(200);
    return parse(response);
  }

  private JsonNode refused(String path, int status) {
    var response = send("GET", path, null, null, null);
    assertThat(response.statusCode()).as(path + " " + response.body()).isEqualTo(status);
    var body = parse(response);
    assertThat(body.has("items") || body.has("data")).isFalse();
    assertThat(body.path("message").asText()).isNotBlank();
    return body;
  }

  private static String q(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

  private static List<String> values(JsonNode items, String field) {
    return StreamSupport.stream(items.spliterator(), false).map(row -> row.path(field).asText()).toList();
  }

  private JsonNode only(JsonNode items) {
    assertThat(items).hasSize(1);
    return items.get(0);
  }

  private static void number(JsonNode node, String expected) {
    assertThat(node.isTextual()).as("decimal string, was " + node).isTrue();
    assertThat(new BigDecimal(node.asText())).isEqualByComparingTo(expected);
  }

  // ---- search and profile ----
  @Test void searchMatchesCodeAndVietnameseNameAndKeepsExchangesApart() {
    String name = "Công ty Cổ phần Đường Thử nghiệm " + PREFIX;
    var hose = listing("SAME", "HOSE", name, "Thực phẩm");
    var hnx = listing("SAME", "HNX", "Ngân hàng Khác " + PREFIX, null);

    var byCode = get("/api/v1/securities?search=" + hose.symbol().toLowerCase(Locale.ROOT));
    assertThat(byCode.path("total").asLong()).isEqualTo(2);
    assertThat(values(byCode.path("items"), "exchange")).containsExactly("HNX", "HOSE");
    for (String term : List.of(name, "Đường Thử nghiệm " + PREFIX, Normalizer.normalize(name, Normalizer.Form.NFD))) {
      var row = only(get("/api/v1/securities?search=" + q(term)).path("items"));
      assertThat(row.path("id").asText()).isEqualTo(hose.id().toString());
      assertThat(row.path("companyName").asText()).isEqualTo(name);
    }
    if (Boolean.TRUE.equals(db.queryForObject("select 'ĐƯỜNG' ilike 'đường'", Boolean.class)))
      assertThat(only(get("/api/v1/securities?search=" + q(name.toUpperCase(Locale.ROOT))).path("items")).path("id").asText())
          .isEqualTo(hose.id().toString());

    refused("/api/v1/securities/" + hose.symbol(), 409);
    for (var expected : List.of(hose, hnx)) {
      var detail = get("/api/v1/securities/" + expected.symbol() + "?exchange=" + expected.exchange()).path("data");
      assertThat(detail.path("id").asText()).isEqualTo(expected.id().toString());
      assertThat(detail.path("company").path("id").asText()).isEqualTo(expected.company().toString());
      assertThat(detail.path("company").path("updatedAt").asText()).isNotBlank();
    }
    assertThat(get("/api/v1/securities/" + hnx.symbol() + "?exchange=HNX").path("data").get("industryName").isNull()).isTrue();
    assertThat(get("/api/v1/securities?search=ZZ-NOT-FOUND").path("items")).isEmpty();
    assertThat(get("/api/v1/securities?search=").path("total").asLong()).isGreaterThanOrEqualTo(2);
    refused("/api/v1/securities/ZZ-NOT-FOUND", 404);
    refused("/api/v1/companies/" + UUID.randomUUID(), 404);
  }

  @Test void pagesNeitherDropNorRepeatRowsAndBadInputIsRefused() {
    var expected = new ArrayList<String>();
    for (int i = 0; i < 101; i++) expected.add(listing(i < 51 ? "QA%02d".formatted(i) : "QB%02d".formatted(i - 51)).symbol());
    for (var scenario : Map.of(PREFIX + "QA", 51, PREFIX + "Q", 101).entrySet()) {
      for (int size : List.of(7, 25, 50, 100)) {
        var seen = new ArrayList<String>();
        JsonNode page;
        int number = 0;
        do {
          page = get("/api/v1/securities?search=" + scenario.getKey() + "&page=" + number + "&size=" + size);
          assertThat(page.path("total").asInt()).isEqualTo(scenario.getValue());
          assertThat(page.path("page").asInt()).isEqualTo(number);
          assertThat(page.path("size").asInt()).isEqualTo(size);
          assertThat(page.path("meta").path("numberEncoding").asText()).isEqualTo("DECIMAL_STRING");
          assertThat(page.path("items")).hasSize(Math.min(size, scenario.getValue() - seen.size()));
          seen.addAll(values(page.path("items"), "symbol"));
          number++;
        } while (page.path("hasNext").asBoolean());
        assertThat(seen).containsExactlyElementsOf(expected.subList(0, scenario.getValue()));
        var beyond = get("/api/v1/securities?search=" + scenario.getKey() + "&page=" + number + "&size=" + size);
        assertThat(beyond.path("items")).isEmpty();
        assertThat(beyond.path("total").asInt()).isEqualTo(scenario.getValue());
      }
    }
    for (String query : List.of("page=-1", "size=0", "size=101", "page=abc", "page=10001&size=1", "exchange=%27%3Bdrop"))
      assertThat(refused("/api/v1/securities?" + query, 400).path("category").asText()).isEqualTo("VALIDATION");
    String symbol = expected.getFirst();
    refused("/api/v1/securities/" + symbol + "/prices?from=2026-02-02&to=2026-02-01", 400);
    refused("/api/v1/securities/" + symbol + "/statements?type=INVENTED", 400);
    refused("/api/v1/securities/" + symbol + "/statements?period=Q5", 400);
    refused("/api/v1/unknown-route", 404);
  }

  // ---- statements ----
  @Test void restatementReplacesThePublicReportAndKeepsTheOldRevision() {
    var owner = listing("RST");
    report(owner, "balance_sheet", "2026-Q1", Map.of("TOTAL_ASSETS", "7"));
    report(owner, "balance_sheet", "2025-FY", Map.of("TOTAL_ASSETS", "5"));
    report(owner, "income_statement", "2026-Q2", Map.of("NET_SALES", "3"));
    var a = report(owner, "balance_sheet", "2026-Q2", Map.of("TOTAL_ASSETS", "100"));
    String base = "/api/v1/securities/" + owner.symbol();
    String list = base + "/statements?exchange=HOSE&type=BALANCE_SHEET&period=Q2&from=2026-06-30&to=2026-06-30";

    var first = only(get(list).path("items"));
    assertVisible(owner, first, a, 1, "100");
    var b = report(owner, "balance_sheet", "2026-Q2", Map.of("TOTAL_ASSETS", "120"));
    var second = only(get(list).path("items"));
    assertVisible(owner, second, b, 2, "120");
    refused(base + "/statements/" + first.path("id").asText(), 404);
    refused(base + "/statements/" + first.path("id").asText() + "/lineage", 404);

    // Both revisions, their raw payloads and checksums survive; their validity intervals do not overlap.
    var history = db.queryForList("""
        select s.revision_no,s.is_current,s.is_canonical,s.effective_from,s.effective_to,i.value,i.raw_value,
               r.payload::text payload,r.checksum_sha256 checksum,v.status,v.checksum_sha256 version_checksum
        from financial_statements s join financial_statement_items i on i.financial_statement_id=s.id
        join raw_payloads r on r.id=s.raw_payload_id join data_versions v on v.id=s.data_version_id
        join financial_periods p on p.id=s.financial_period_id
        where s.company_id=? and s.statement_type='BALANCE_SHEET' and p.period_type='Q2' order by s.revision_no""", owner.company());
    assertThat(history).hasSize(2);
    assertThat(history).extracting(row -> ((BigDecimal) row.get("value")).intValueExact()).containsExactly(100, 120);
    assertThat(history).extracting(row -> row.get("raw_value")).containsExactly("100", "120");
    assertThat(history).extracting(row -> row.get("is_current")).containsExactly(false, true);
    assertThat(history).extracting(row -> row.get("is_canonical")).containsExactly(false, true);
    assertThat(history).allSatisfy(row -> assertThat(row.get("checksum")).isEqualTo(row.get("version_checksum")));
    assertThat((java.sql.Timestamp) history.get(0).get("effective_to")).isBeforeOrEqualTo((java.sql.Timestamp) history.get(1).get("effective_from"));

    // The period matrix holds one Q2 cell, not A+B, and never mixes in the annual report.
    var matrix = get(base + "/financials?type=BALANCE_SHEET&period=QUARTER&codes=TOTAL_ASSETS").path("data");
    assertThat(values(matrix.path("periods"), "periodType")).containsExactly("Q1", "Q2");
    var cells = only(matrix.path("series")).path("values");
    assertThat(cells).hasSize(2);
    assertThat(StreamSupport.stream(cells.spliterator(), false).map(cell -> new BigDecimal(cell.path("value").asText()).intValueExact()))
        .containsExactly(7, 120);
    var annual = get(base + "/financials?type=BALANCE_SHEET&period=FY&codes=TOTAL_ASSETS").path("data");
    assertThat(values(annual.path("periods"), "periodType")).containsExactly("FY");
    assertThat(values(get(base + "/periods").path("data"), "periodType")).containsExactly("Q2", "Q1", "FY");
  }

  private void assertVisible(Listing owner, JsonNode row, UUID[] batch, int revision, String value) {
    assertThat(row.path("statementType").asText()).isEqualTo("BALANCE_SHEET");
    assertThat(row.path("periodEnd").asText()).isEqualTo("2026-06-30");
    assertThat(row.path("sourceCode").asText()).isEqualTo("VNDIRECT");
    assertThat(row.path("versionId").asText()).isEqualTo(batch[1].toString());
    assertThat(row.path("revision").asInt()).isEqualTo(revision);
    String path = "/api/v1/securities/" + owner.symbol() + "/statements/" + row.path("id").asText();
    var detail = get(path).path("data");
    assertThat(detail.path("currency").asText()).isEqualTo("VND");
    assertThat(detail.path("unitScale").asText()).isEqualTo("1");
    var item = only(detail.path("items"));
    number(item.path("value"), value);
    assertThat(item.path("unit").asText()).isEqualTo("VND");
    var lineage = get(path + "/lineage").path("data");
    assertThat(lineage.path("versionId").asText()).isEqualTo(batch[1].toString());
    assertThat(lineage.path("versionStatus").asText()).isEqualTo("ACTIVATED");
    assertThat(lineage.path("sourceUrl").asText()).isEqualTo("https://example.org/report");
    assertThat(lineage.path("sourceFetchedAt").asText()).isNotBlank();
  }

  @Test void unknownUnitScaleAndPeriodStayUnknown() {
    var owner = listing("UNK");
    var stored = report(owner, CAFEF, "balance_sheet", "2026-Q2", 1L, null, Map.of("LIABILITIES", "60", "OWNERS_EQUITY", "40"));
    // Statements stored before the unit became mandatory stay public, with their unit shown as unknown.
    db.update("update financial_statements set currency=null,unit_scale=null where data_version_id=?", stored[1]);
    db.update("update financial_statement_items set unit=null where financial_statement_id in (select id from financial_statements where data_version_id=?)", stored[1]);
    String base = "/api/v1/securities/" + owner.symbol();
    var row = only(get(base + "/statements").path("items"));
    for (String field : List.of("currency", "unitScale", "publishedAt"))
      assertThat(row.has(field) && row.get(field).isNull()).as(field).isTrue();
    var detail = get(base + "/statements/" + row.path("id").asText()).path("data");
    assertThat(detail.path("items")).hasSize(2).allSatisfy(item -> assertThat(item.get("unit").isNull()).isTrue());
    var series = get(base + "/financials?type=BALANCE_SHEET&codes=LIABILITIES,TOTAL_ASSETS").path("data");
    var line = only(series.path("series"));
    for (String field : List.of("unit", "currency", "unitScale")) assertThat(line.get(field).isNull()).as(field).isTrue();
    assertThat(values(series, "missingCodes")).isNotNull();
    assertThat(series.path("missingCodes").get(0).asText()).isEqualTo("TOTAL_ASSETS");
    assertThat(get(base + "/statements?period=Q3").path("items")).isEmpty();
    assertThat(get(base + "/data-status").path("data").path("limitations").toString()).contains("PUBLICATION_DATES_INCOMPLETE");

    // Without a verified unit no ratio is derived at all.
    calculate(owner);
    var ratio = only(get("/api/v1/securities/compare?symbols=" + owner.symbol() + "&origin=DERIVED&codes=LIABILITIES_TO_EQUITY&asOf=2026-09-30")
        .path("data").path("securities")).path("metrics").get(0);
    assertThat(ratio.path("metricState").asText()).isEqualTo("MISSING");
    assertThat(ratio.get("value").isNull()).isTrue();
  }

  // ---- ratios ----
  private JsonNode metric(Listing owner, String code, String periodEnd) {
    return get("/api/v1/securities/" + owner.symbol() + "/metrics?origin=DERIVED&codes=" + code + "&from=" + periodEnd + "&to=" + periodEnd)
        .path("items");
  }

  private void unavailable(JsonNode items, String reason) {
    var row = only(items);
    assertThat(row.has("value") && row.get("value").isNull()).as("null value in " + row).isTrue();
    assertThat(row.path("valueText").asText()).contains("Không tính được").contains(reason);
    assertThat(row.path("reason")).isEqualTo(row.path("valueText"));
  }

  @Test void ratiosAndGrowthMatchHandCalculationAndFollowRestatements() {
    var owner = listing("RAT");
    report(owner, "balance_sheet", "2026-Q2", Map.of("LIABILITIES", "60", "OWNERS_EQUITY", "40"));
    report(owner, "income_statement", "2025-Q2", Map.of("NET_SALES", "100", "NET_PROFIT_AFTER_TAX", "-5"));
    report(owner, "income_statement", "2025-FY", Map.of("NET_SALES", "999", "NET_PROFIT_AFTER_TAX", "999"));
    report(owner, "income_statement", "2026-Q1", Map.of("NET_SALES", "500", "NET_PROFIT_AFTER_TAX", "1"));
    report(owner, "income_statement", "2026-Q2", Map.of("NET_SALES", "120", "NET_PROFIT_AFTER_TAX", "12"));
    calculate(owner);

    var debt = only(metric(owner, "LIABILITIES_TO_EQUITY", "2026-06-30"));
    number(debt.path("value"), "1.5");
    assertThat(debt.path("unit").asText()).isEqualTo("x");
    var growth = only(metric(owner, "REVENUE_GROWTH_YOY", "2026-06-30"));
    number(growth.path("value"), "20");
    assertThat(growth.path("unit").asText()).isEqualTo("%");
    assertThat(growth.path("periodType").asText()).isEqualTo("Q2");
    assertThat(growth.path("periodEnd").asText()).isEqualTo("2026-06-30");
    assertThat(growth.path("sourceCode").asText()).isEqualTo("VNDIRECT");
    var lineage = get("/api/v1/securities/" + owner.symbol() + "/metrics/" + growth.path("id").asText() + "/lineage").path("data");
    assertThat(lineage.path("origin").asText()).isEqualTo("DERIVED");
    assertThat(lineage.path("catalogFormula").asText()).isNotBlank();
    unavailable(metric(owner, "NET_INCOME_GROWTH_YOY", "2026-06-30"), "mẫu số âm");
    // Q1 2025 was never reported; neither Q4 nor the annual report may stand in for it.
    unavailable(metric(owner, "REVENUE_GROWTH_YOY", "2026-03-31"), "cùng kỳ năm trước");

    // Restating only the comparison quarter must hide the old 20% before the ratios are rebuilt.
    report(owner, "income_statement", "2025-Q2", Map.of("NET_SALES", "80", "NET_PROFIT_AFTER_TAX", "6"));
    assertThat(metric(owner, "REVENUE_GROWTH_YOY", "2026-06-30")).isEmpty();
    refused("/api/v1/securities/" + owner.symbol() + "/metrics/" + growth.path("id").asText() + "/lineage", 404);
    calculate(owner);
    number(only(metric(owner, "REVENUE_GROWTH_YOY", "2026-06-30")).path("value"), "50");
    number(only(metric(owner, "NET_INCOME_GROWTH_YOY", "2026-06-30")).path("value"), "100");
    assertThat(db.queryForObject("select value from financial_metrics where id=?::uuid", BigDecimal.class, growth.path("id").asText()))
        .isEqualByComparingTo("20");

    // Zero equity after a restatement: no stale 1.5, no zero, no Infinity.
    report(owner, "balance_sheet", "2026-Q2", Map.of("LIABILITIES", "80", "OWNERS_EQUITY", "0"));
    assertThat(metric(owner, "LIABILITIES_TO_EQUITY", "2026-06-30")).isEmpty();
    calculate(owner);
    unavailable(metric(owner, "LIABILITIES_TO_EQUITY", "2026-06-30"), "mẫu số bằng 0");
    var compared = only(get("/api/v1/securities/compare?symbols=" + owner.symbol() + "&origin=DERIVED&codes=LIABILITIES_TO_EQUITY&asOf=2026-09-30")
        .path("data").path("securities")).path("metrics").get(0);
    assertThat(compared.path("metricState").asText()).isEqualTo("NOT_COMPUTABLE");
    assertThat(compared.get("value").isNull()).isTrue();
    assertThat(compared.path("reason").asText()).contains("mẫu số bằng 0");
    assertThat(compared.path("periodType").asText()).isEqualTo("Q2");
    assertThat(get("/api/v1/market/screener?origin=DERIVED&metric=LIABILITIES_TO_EQUITY&min=0&asOf=2026-09-30&search=" + owner.symbol())
        .path("items")).isEmpty();
    int stored = db.queryForObject("select count(*) from financial_metrics where company_id=?", Integer.class, owner.company());
    calculate(owner);
    assertThat(db.queryForObject("select count(*) from financial_metrics where company_id=?", Integer.class, owner.company())).isEqualTo(stored);
  }

  @Test void missingInputsAndDifferentBasesGiveAReasonAndScalesAreNormalized() {
    var owner = listing("MIS");
    report(owner, "balance_sheet", "2026-Q1", Map.of("LIABILITIES", "60"));
    report(owner, "balance_sheet", "2026-Q2", Map.of("LIABILITIES", "60", "OWNERS_EQUITY", "-40"));
    calculate(owner);
    unavailable(metric(owner, "LIABILITIES_TO_EQUITY", "2026-03-31"), "thiếu số liệu mẫu số");
    unavailable(metric(owner, "LIABILITIES_TO_EQUITY", "2026-06-30"), "mẫu số âm");
    assertThat(metric(owner, "CURRENT_RATIO", "2026-06-30")).as("nothing reported, nothing claimed").isEmpty();

    var scaled = listing("MSC");
    report(scaled, VNDIRECT, "income_statement", "2025-Q2", 1000L, "STANDALONE_QUARTER", Map.of("NET_SALES", "100", "NET_PROFIT_AFTER_TAX", "10"));
    report(scaled, VNDIRECT, "income_statement", "2026-Q2", 1L, "STANDALONE_QUARTER", Map.of("NET_SALES", "120000", "NET_PROFIT_AFTER_TAX", "24000"));
    report(scaled, VNDIRECT, "income_statement", "2025-Q3", 1L, "STANDALONE_QUARTER", Map.of("NET_SALES", "100", "NET_PROFIT_AFTER_TAX", "10"));
    report(scaled, VNDIRECT, "income_statement", "2026-Q3", 1L, "YTD", Map.of("NET_SALES", "300", "NET_PROFIT_AFTER_TAX", "15"));
    calculate(scaled);
    number(only(metric(scaled, "REVENUE_GROWTH_YOY", "2026-06-30")).path("value"), "20");
    unavailable(metric(scaled, "REVENUE_GROWTH_YOY", "2026-09-30"), "khác cơ sở");
    var trend = get("/api/v1/securities/" + scaled.symbol() + "/metrics?origin=DERIVED&codes=NET_MARGIN&from=2026-01-01&to=2026-12-31").path("items");
    assertThat(values(trend, "periodEnd")).containsExactly("2026-09-30", "2026-06-30");
    number(trend.get(0).path("value"), "5");
    number(trend.get(1).path("value"), "20");
  }

  @Test void comparisonKeepsPeriodUnitSourceAndMissingValues() {
    var full = listing("CPA");
    var partial = listing("CPB");
    for (var owner : List.of(full, partial))
      report(owner, "income_statement", "2026-Q2", owner == full
          ? Map.of("NET_SALES", "200", "NET_PROFIT_AFTER_TAX", "24", "GROSS_PROFIT", "50") : Map.of("NET_SALES", "100", "NET_PROFIT_AFTER_TAX", "8"));
    calculate(full);
    calculate(partial);
    String symbols = full.symbol() + "," + partial.symbol();
    var data = get("/api/v1/securities/compare?symbols=" + symbols + "," + full.symbol()
        + "&origin=DERIVED&codes=NET_MARGIN,GROSS_MARGIN,NOPE&asOf=2026-06-30").path("data");
    assertThat(values(data.path("securities"), "symbol")).containsExactly(full.symbol(), partial.symbol());
    assertThat(data.path("unknownCodes").get(0).asText()).isEqualTo("NOPE");
    var margins = StreamSupport.stream(data.path("securities").spliterator(), false).flatMap(s -> StreamSupport.stream(s.path("metrics").spliterator(), false))
        .collect(Collectors.groupingBy(m -> m.path("metricCode").asText()));
    assertThat(margins.get("NET_MARGIN")).allSatisfy(m -> {
      assertThat(m.path("asOfDate").asText()).isEqualTo("2026-06-30");
      assertThat(m.path("periodType").asText()).isEqualTo("Q2");
      assertThat(m.path("periodEnd").asText()).isEqualTo("2026-06-30");
      assertThat(m.get("reason").isNull()).isTrue();
      assertThat(m.path("unit").asText()).isEqualTo("%");
      assertThat(m.path("sourceCode").asText()).isEqualTo("VNDIRECT");
      assertThat(m.path("calculationVersion").asText()).isEqualTo("historical-actual-ratios-v1");
    });
    number(margins.get("NET_MARGIN").get(0).path("value"), "12");
    number(margins.get("NET_MARGIN").get(1).path("value"), "8");
    number(margins.get("GROSS_MARGIN").get(0).path("value"), "25");
    var unknown = margins.get("GROSS_MARGIN").get(1);
    assertThat(unknown.get("value").isNull()).isTrue();
    assertThat(unknown.path("metricState").asText()).isEqualTo("NOT_COMPUTABLE");
    assertThat(unknown.path("reason").asText()).contains("thiếu số liệu tử số");
    var absent = only(get("/api/v1/securities/compare?symbols=" + partial.symbol() + "&codes=ROE&asOf=2026-06-30")
        .path("data").path("securities")).path("metrics").get(0);
    assertThat(absent.path("metricState").asText()).isEqualTo("MISSING");
    assertThat(absent.path("reason").asText()).isEqualTo("Chưa có số liệu");
    assertThat(absent.get("periodEnd").isNull()).isTrue();
    refused("/api/v1/securities/compare?symbols=" + full.symbol() + ",NOTREAL9&codes=NET_MARGIN", 404);
    refused("/api/v1/securities/compare?symbols=&codes=NET_MARGIN", 400);
  }

  @Test void comparisonAcceptsAnExchangePerSymbol() {
    var hose = listing("TWO");
    var hnx = listing("TWO", "HNX", PREFIX + " namesake", null);
    var other = listing("ONE");
    String path = "/api/v1/securities/compare?codes=ROE&symbols=", symbol = hose.symbol();
    var both = get(path + symbol + ":HOSE," + symbol + ":hnx," + symbol + ":HOSE," + other.symbol()).path("data").path("securities");
    assertThat(values(both, "id")).containsExactly(hose.id().toString(), hnx.id().toString(), other.id().toString());
    assertThat(values(both, "exchange")).containsExactly("HOSE", "HNX", "HOSE");
    assertThat(values(get(path + symbol + ":HNX," + other.symbol() + "&exchange=HOSE").path("data").path("securities"), "exchange"))
        .containsExactly("HNX", "HOSE");
    refused(path + symbol, 409);
    refused(path + symbol + ":UPCOM", 404);
    refused(path + symbol + ":", 400);
    refused(path + symbol + ":HOSE:HNX", 400);
    refused(path + "," + symbol + ":HOSE", 400);
    var eleven = IntStream.range(0, 11).mapToObj(i -> listing("LIM%02d".formatted(i)).symbol()).toList();
    assertThat(get(path + String.join(",", eleven.subList(0, 10))).path("data").path("securities")).hasSize(10);
    refused(path + String.join(",", eleven), 400);
  }

  @Test void publishedLocalForecastNamesItsPackageVersion() {
    var owner = listing("LOC");
    String insert = "insert into local_ai_public_forecasts(security_id,package_version,cutoff,public_result,visible,changed_by) values (?,?,'2026-06-30','{\"research\":true}',?,'fixture')";
    db.update(insert, owner.id(), "market-suite-v2", true);
    db.update(insert, owner.id(), "market-suite-v1", false);
    var row = only(get("/api/v1/securities/" + owner.symbol() + "/local-ai-forecasts").path("items"));
    assertThat(row.path("packageVersion").asText()).isEqualTo("market-suite-v2");
    assertThat(row.path("research").asBoolean()).isTrue();
  }

  @Test void screenerCombinesFiltersSortsAndNeverTreatsMissingAsZero() {
    var version = activated("FINANCIAL_METRIC");
    var values = new LinkedHashMap<Listing, String>();
    values.put(listing("SCA"), "12");
    values.put(listing("SCB"), "8");
    values.put(listing("SCC"), null);
    values.put(listing("SCD"), "20");
    values.put(listing("SCE", "HNX", PREFIX + " other exchange", null), "30");
    long roe = db.queryForObject("select id from metric_definitions where code='ROE'", Long.class);
    values.forEach((owner, value) -> {
      if (value != null) db.update("insert into financial_metrics(company_id,security_id,metric_definition_id,as_of_date,value,data_source_id,data_version_id,is_canonical) "
          + "values (?,?,?,'2026-06-30',?,?,?,true)", owner.company(), owner.id(), roe, new BigDecimal(value), VNDIRECT, version);
    });
    String path = "/api/v1/market/screener?exchange=HOSE&asOf=2026-09-30&search=" + PREFIX + "SC";
    String filter = path + "&metric=ROE&min=10&sort=METRIC_DESC&size=1&page=";
    var first = get(filter + 0);
    var second = get(filter + 1);
    assertThat(first.path("total").asInt()).isEqualTo(2);
    assertThat(only(first.path("items")).path("symbol").asText()).isEqualTo(PREFIX + "SCD");
    assertThat(only(second.path("items")).path("symbol").asText()).isEqualTo(PREFIX + "SCA");
    assertThat(first.path("items").get(0).path("unit").asText()).isEqualTo("%");
    assertThat(second.path("hasNext").asBoolean()).isFalse();
    var all = get(path + "&metric=ROE&sort=METRIC_ASC").path("items");
    assertThat(values(all, "symbol")).containsExactly(PREFIX + "SCB", PREFIX + "SCA", PREFIX + "SCD", PREFIX + "SCC");
    assertThat(all.get(3).get("value").isNull()).isTrue();
    assertThat(all.get(3).path("metricState").asText()).isEqualTo("MISSING");
    assertThat(all.get(3).path("reason").asText()).isEqualTo("Chưa có số liệu");
    assertThat(all.get(0).get("reason").isNull()).isTrue();
    assertThat(values(get(path).path("items"), "symbol")).hasSize(4);
  }

  // ---- market, macro and news ----
  @Test void pricesKeepTradingDaysOnlyAndCarrySourceAndUnits() {
    var owner = listing("PRC");
    var version = activated("MARKET_PRICE");
    var rejected = batch("MARKET_PRICE", "MARKET_PRICE", "REJECTED", VNDIRECT, null, json.createObjectNode())[1];
    UUID index = UUID.randomUUID();
    db.update("insert into market_indices(id,code,name) values (?,?,'Fixture index')", index, PREFIX + "IDX");
    // Thursday, Friday and Monday; the weekend in between has no session.
    var days = List.of("2026-06-11", "2026-06-12", "2026-06-15");
    for (int i = 0; i < 3; i++) {
      db.update("insert into market_prices(security_id,data_source_id,data_version_id,price_timestamp,interval_code,open_price,high_price,low_price,close_price,volume,is_canonical,price_basis) "
          + "values (?,?,?,?::timestamptz,'1d',10,12,9,?,1000,true,'UNADJUSTED')", owner.id(), VNDIRECT, version, days.get(i) + "T08:00:00Z", 10 + i);
      db.update("insert into index_prices(market_index_id,data_source_id,data_version_id,price_timestamp,interval_code,close_value,is_canonical) "
          + "values (?,?,?,?::timestamptz,'1d',?,true)", index, VNDIRECT, version, days.get(i) + "T08:00:00Z", 1200 + i);
    }
    db.update("insert into market_prices(security_id,data_source_id,data_version_id,price_timestamp,interval_code,close_price,is_canonical) "
        + "values (?,?,?,'2026-06-12T09:00:00Z','1d',1,false)", owner.id(), CAFEF, rejected);
    var prices = get("/api/v1/securities/" + owner.symbol() + "/prices?from=2026-06-11&to=2026-06-15").path("items");
    assertThat(values(prices, "tradingDate")).containsExactlyElementsOf(days);
    number(prices.get(1).path("close"), "11");
    number(prices.get(1).path("high"), "12");
    assertThat(prices).allSatisfy(row -> {
      assertThat(row.path("currency").asText()).isEqualTo("VND");
      assertThat(row.path("volumeUnit").asText()).isEqualTo("SHARES");
      assertThat(row.path("sourceCode").asText()).isEqualTo("VNDIRECT");
    });
    assertThat(prices.get(0).get("tradingValue").isNull()).isTrue();
    assertThat(get("/api/v1/securities/" + owner.symbol() + "/prices?from=2026-06-13&to=2026-06-14").path("items")).isEmpty();
    var indexPrices = get("/api/v1/indices/" + PREFIX + "IDX/prices?from=2026-06-12&to=2026-06-15").path("items");
    assertThat(values(indexPrices, "tradingDate")).containsExactly("2026-06-12", "2026-06-15");
    refused("/api/v1/indices/" + PREFIX + "IDX/prices?from=2026-06-15&to=2026-06-12", 400);
  }

  @Test void indexMembersMacroForeignAndReferenceKeepTheirOwnObservation() {
    var hose = listing("MEM", "HOSE", PREFIX + " member", null);
    listing("MEM", "HNX", PREFIX + " namesake", null);
    var old = listing("MEO");
    UUID index = UUID.randomUUID();
    db.update("insert into market_indices(id,code,name) values (?,?,'Fixture members')", index, PREFIX + "V30");
    db.update("insert into security_index_memberships(market_index_id,security_id,effective_from,effective_to) values (?,?,'2026-01-01','2026-07-01'),(?,?,'2026-07-01',null)",
        index, old.id(), index, hose.id());
    var members = only(get("/api/v1/indices/" + PREFIX + "V30/members?asOf=2026-07-01").path("items"));
    assertThat(members.path("symbol").asText()).isEqualTo(hose.symbol());
    assertThat(members.path("exchange").asText()).isEqualTo("HOSE");
    assertThat(members.path("companyName").asText()).isEqualTo(PREFIX + " member");
    assertThat(members.path("effectiveFrom").asText()).isEqualTo("2026-07-01");
    assertThat(values(get("/api/v1/indices/" + PREFIX + "V30/members?asOf=2026-06-30").path("items"), "symbol")).containsExactly(old.symbol());

    var macroVersion = activated("MACRO_DATA");
    UUID gdp = UUID.randomUUID(), cpi = UUID.randomUUID(), empty = UUID.randomUUID();
    db.update("insert into macro_series(id,data_source_id,code,name,frequency,unit) values (?,18,?,'GDP','YEARLY','USD'),(?,19,?,'CPI','QUARTERLY','%'),(?,18,?,'Empty','YEARLY','x')",
        gdp, PREFIX + "GDP", cpi, PREFIX + "CPI", empty, PREFIX + "NIL");
    db.update("insert into macro_observations(macro_series_id,observation_date,value,data_version_id) values (?,'2024-12-31',100,?),(?,'2025-12-31',120,?),(?,'2025-03-31',2,?),(?,'2025-06-30',4,?)",
        gdp, macroVersion, gdp, macroVersion, cpi, macroVersion, cpi, macroVersion);
    var gdpRows = get("/api/v1/macro/series/" + gdp + "/observations?from=2024-01-01&to=2026-01-01").path("items");
    assertThat(values(gdpRows, "date")).containsExactly("2024-12-31", "2025-12-31");
    number(gdpRows.get(1).path("value"), "120");
    assertThat(values(gdpRows, "unit")).containsOnly("USD");
    var cpiRow = only(get("/api/v1/macro/series/" + cpi + "/observations?from=2025-04-01&to=2026-01-01").path("items"));
    number(cpiRow.path("value"), "4");
    assertThat(cpiRow.path("unit").asText()).isEqualTo("%");
    assertThat(cpiRow.path("sourceCode").asText()).isEqualTo("BIS_MACRO");
    assertThat(get("/api/v1/macro/series/" + empty + "/observations").path("items")).isEmpty();

    var foreign = batch("SECURITY_FOREIGN", "SECURITY_FOREIGN", "ACTIVATED", VNDIRECT, hose, json.createObjectNode());
    for (int day = 1; day <= 3; day++)
      db.update("insert into security_foreign_observations(id,security_id,trading_date,data_source_id,raw_payload_id,data_version_id,buy_volume,sell_volume,source_observed_at,source_record,is_canonical) "
              + "values (?,?,?,?,?,?,1000,?,now(),'{}',true)", UUID.randomUUID(), hose.id(), LocalDate.of(2026, 6, day), VNDIRECT, foreign[0], foreign[1],
          day == 3 ? null : new BigDecimal(400));
    String trades = "/api/v1/securities/" + hose.symbol() + "/foreign-trades?exchange=HOSE&from=2026-06-01&to=2026-06-30&size=2&page=";
    var firstPage = get(trades + 0).path("items");
    var last = only(get(trades + 1).path("items"));
    assertThat(values(firstPage, "tradingDate")).containsExactly("2026-06-01", "2026-06-02");
    number(firstPage.get(0).path("buyVolume"), "1000");
    number(firstPage.get(0).path("sellVolume"), "400");
    assertThat(firstPage.get(0).path("volumeUnit").asText()).isEqualTo("SHARES");
    assertThat(last.path("tradingDate").asText()).isEqualTo("2026-06-03");
    assertThat(last.get("sellVolume").isNull()).isTrue();
    assertThat(firstPage.get(0).get("buyValue").isNull()).isTrue();
    var cafef = batch("SECURITY_FOREIGN", "SECURITY_FOREIGN", "ACTIVATED", CAFEF, hose, json.createObjectNode());
    db.update("insert into security_foreign_observations(id,security_id,trading_date,data_source_id,raw_payload_id,data_version_id,buy_volume,source_observed_at,source_record,is_canonical) "
            + "values (?,?,'2026-07-01',?,?,?,2300,now(),'{\"GtMua\": 14145000, \"GtBan\": null}',true)", UUID.randomUUID(), hose.id(), CAFEF, cafef[0], cafef[1]);
    var valued = only(get("/api/v1/securities/" + hose.symbol() + "/foreign-trades?exchange=HOSE&from=2026-07-01&to=2026-07-01").path("items"));
    number(valued.path("buyValue"), "14145000");
    assertThat(valued.get("sellValue").isNull()).isTrue();
    assertThat(valued.path("valueUnit").asText()).isEqualTo("VND");
    assertThat(get("/api/v1/securities/" + hose.symbol() + "/foreign-trades?exchange=HNX&from=2026-06-01&to=2026-06-30").path("items")).isEmpty();

    var secondReference = batch("SECURITY_REFERENCE", "SECURITY_REFERENCE", "ACTIVATED", CAFEF, hose, json.createObjectNode());
    db.update("insert into security_reference_observations(id,security_id,data_source_id,raw_payload_id,data_version_id,observed_at,outstanding_shares,source_record) "
            + "values (?,?,?,?,?,'2026-06-01T03:00:00Z',5000,'{}'),(?,?,?,?,?,'2026-06-02T03:00:00Z',null,'{}')",
        UUID.randomUUID(), hose.id(), VNDIRECT, foreign[0], foreign[1], UUID.randomUUID(), hose.id(), CAFEF, secondReference[0], secondReference[1]);
    String references = "/api/v1/securities/" + hose.symbol() + "/reference-observations?exchange=HOSE&from=2026-06-01&to=2026-06-30&size=1&page=";
    var newest = only(get(references + 0).path("items"));
    var older = only(get(references + 1).path("items"));
    assertThat(newest.path("sourceCode").asText()).isEqualTo("CAFEF");
    assertThat(newest.get("outstandingShares").isNull()).isTrue();
    assertThat(older.path("sourceCode").asText()).isEqualTo("VNDIRECT");
    number(older.path("outstandingShares"), "5000");
    assertThat(older.path("observedAt").asText()).isEqualTo("2026-06-01T03:00:00Z");
  }

  @Test void newsStaysWithItsCompanyAndDoesNotInventContent() {
    var owner = listing("NWA");
    var other = listing("NWB");
    var raw = batch("NEWS", "NEWS_DATA", "ACTIVATED", 7, null, json.createObjectNode())[0];
    UUID linkOnly = UUID.randomUUID(), unrelated = UUID.randomUUID(), duplicate = UUID.randomUUID();
    String insert = "insert into news_articles(id,data_source_id,raw_payload_id,title,canonical_url,url_hash,published_at,duplicate_of_news_article_id,dedup_status) values (?,7,?,?,?,?,?::timestamptz,?,?)";
    String url = "https://example.org/" + PREFIX;
    db.update(insert, linkOnly, raw, PREFIX + " Bài chỉ có liên kết", url + "/a", hashes.sha256(url + "a"), "2026-06-01T02:00:00Z", null, "UNIQUE");
    db.update(insert, unrelated, raw, PREFIX + " Khác", url + "/b", hashes.sha256(url + "b"), "2026-06-02T02:00:00Z", null, "UNIQUE");
    db.update(insert, duplicate, raw, PREFIX + " Trùng", url + "/a", hashes.sha256(url + "c"), "2026-06-01T02:00:00Z", linkOnly, "DUPLICATE");
    for (var link : Map.of(linkOnly, owner, duplicate, owner, unrelated, other).entrySet())
      db.update("insert into news_article_companies(news_article_id,company_id,security_id) values (?,?,?)", link.getKey(), link.getValue().company(), link.getValue().id());
    var row = only(get("/api/v1/news?symbol=" + owner.symbol() + "&exchange=HOSE").path("items"));
    assertThat(row.path("id").asText()).isEqualTo(linkOnly.toString());
    assertThat(row.path("url").asText()).isEqualTo(url + "/a");
    assertThat(row.path("sourceCode").asText()).isEqualTo("NEWS_WEB");
    assertThat(row.path("publishedAt").asText()).isEqualTo("2026-06-01T02:00:00Z");
    assertThat(row.path("hasContent").asBoolean()).isFalse();
    var detail = get("/api/v1/news/" + linkOnly).path("data");
    assertThat(detail.get("contentText").isNull()).isTrue();
    assertThat(only(detail.path("companies")).path("symbol").asText()).isEqualTo(owner.symbol());
    assertThat(get("/api/v1/news/" + linkOnly + "/analysis").path("data")).isEmpty();
    refused("/api/v1/news/" + duplicate, 404);
  }

  // ---- authorization ----
  private final Map<String, UUID> profiles = new HashMap<>();

  /** An active database account per role; tokens are only as good as the account behind them. */
  private UUID account(String name, String role) {
    return profiles.computeIfAbsent(PREFIX + name, username -> {
      UUID profile = UUID.randomUUID();
      db.update("insert into users(id,full_name) values (?,?)", profile, username);
      db.update("insert into accounts(id,user_id,username,email,password_hash,role_id) values (?,?,?,?,'unused',(select id from roles where code=?))",
          UUID.randomUUID(), profile, username, username + "@example.test", role);
      return profile;
    });
  }

  private String signed(String role, Instant expires) throws Exception {
    return signed("fixed" + role, role, expires);
  }

  private String signed(String name, String role, Instant expires) throws Exception {
    UUID profile = account(name, role);
    var claims = new JWTClaimsSet.Builder().issuer("financial-data-api").audience("financial-web").subject(PREFIX + name)
        .jwtID(UUID.randomUUID().toString()).issueTime(Date.from(expires.minusSeconds(3600))).notBeforeTime(Date.from(expires.minusSeconds(3600)))
        .expirationTime(Date.from(expires)).claim("session_version", "3").claim("userId", profile.toString())
        .claim("roles", List.of("ROLE_" + role)).build();
    var token = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
    token.sign(new MACSigner(TestJwt.PROPERTY.substring(TestJwt.PROPERTY.indexOf('=') + 1).getBytes(StandardCharsets.UTF_8)));
    return token.serialize();
  }

  /** Row counts everywhere, and full content for the tables an admin route could change cheaply. */
  private Map<String, String> databaseState() {
    var state = new TreeMap<String, String>();
    for (String table : db.queryForList("select tablename from pg_tables where schemaname='public'", String.class)) {
      long rows = db.queryForObject("select count(*) from \"" + table + "\"", Long.class);
      state.put(table, rows + (rows > 5000 ? "" : db.queryForObject(
          "select coalesce(md5(string_agg(md5(t::text),'' order by md5(t::text))),'') from \"" + table + "\" t", String.class)));
    }
    return state;
  }

  @Test void everyProtectedRouteRefusesMissingForgedExpiredRevokedAndUserTokens() throws Exception {
    String admin = signed("ADMIN", Instant.now().plusSeconds(3600));
    assertThat(send("GET", "/api/admin/console/runtime", admin, null, null).statusCode()).isEqualTo(200);
    String user = signed("USER", Instant.now().plusSeconds(3600));
    String[] parts = user.split("\\.");
    String elevated = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8).replace("ROLE_USER", "ROLE_ADMIN");
    String forged = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(elevated.getBytes(StandardCharsets.UTF_8)) + "." + parts[2];
    String expired = signed("ADMIN", Instant.now().minusSeconds(5));
    String revoked = signed("ADMIN", Instant.now().plusSeconds(3600));
    assertThat(send("POST", "/api/auth/logout", revoked, null, null).statusCode()).isEqualTo(204);
    var credentials = new LinkedHashMap<String, Integer>();
    credentials.put(null, 401);
    credentials.put(forged, 401);
    credentials.put(expired, 401);
    credentials.put(revoked, 401);
    credentials.put(user, 403);

    var protectedRoutes = new TreeSet<String>();
    routes.getHandlerMethods().keySet().forEach(mapping -> {
      for (String pattern : mapping.getPatternValues()) {
        if (!pattern.startsWith("/api/") || pattern.startsWith("/api/v1/") || pattern.startsWith("/api/health") || pattern.startsWith("/api/auth/")) continue;
        var methods = mapping.getMethodsCondition().getMethods();
        String path = pattern.replaceAll("\\{[^{}]*(\\{[^}]*}[^{}]*)*}", UUID.randomUUID().toString());
        for (RequestMethod method : methods.isEmpty() ? Set.of(RequestMethod.GET) : methods) protectedRoutes.add(method + " " + path);
      }
    });
    assertThat(protectedRoutes).hasSizeGreaterThan(60).contains("GET /api/admin/console/commands/events", "POST /api/admin/console/commands");
    var before = databaseState();
    for (String route : protectedRoutes) {
      String[] call = route.split(" ");
      for (var credential : credentials.entrySet()) {
        var response = send(call[0], call[1], credential.getKey(), null, call[0].equals("GET") ? null : "{}");
        assertThat(response.statusCode()).as(route).isEqualTo(credential.getValue());
        assertThat(response.headers().firstValue("content-type").orElse("")).as(route).startsWith("application/json");
        assertThat(parse(response).fieldNames()).toIterable().as(route)
            .isSubsetOf("timestamp", "category", "code", "field", "runId", "upstreamStatus", "message");
        assertThat(parse(response).path("category").asText()).isEqualTo(credential.getValue() == 401 ? "UNAUTHENTICATED" : "ADMIN_ACCESS_DENIED");
      }
    }
    assertThat(databaseState()).isEqualTo(before);
  }

  @Test void tokensFollowTheCurrentRoleAndStatusOfTheAccount() throws Exception {
    String token = signed("switched", "ADMIN", Instant.now().plusSeconds(3600)), name = PREFIX + "switched";
    String records = "/api/admin/console/commands", command = "{\"action\":\"RUN_JOB\",\"input\":{\"jobId\":\"" + UUID.randomUUID() + "\"},\"reason\":\"fixture\"}";
    assertThat(send("GET", records, token, null, null).statusCode()).isEqualTo(200);
    long commands = db.queryForObject("select count(*) from admin_commands", Long.class);

    db.update("update accounts set role_id=(select id from roles where code='USER') where username=?", name);
    assertThat(send("GET", records, token, null, null).statusCode()).isEqualTo(403);
    assertThat(send("POST", records, token, null, command).statusCode()).isEqualTo(403);
    assertThat(send("GET", "/api/admin/console/commands/events", token, null, null).statusCode()).isEqualTo(403);
    assertThat(parse(send("GET", "/api/auth/me", token, null, null)).path("authorities").get(0).asText()).isEqualTo("ROLE_USER");
    assertThat(send("GET", "/api/v1/watchlist", token, null, null).statusCode()).isEqualTo(200);

    db.update("update accounts set role_id=(select id from roles where code='ADMIN') where username=?", name);
    assertThat(send("GET", records, token, null, null).statusCode()).isEqualTo(200);
    for (String status : List.of("LOCKED", "INACTIVE", "PENDING")) {
      db.update("update accounts set status=? where username=?", status, name);
      for (String path : List.of(records, "/api/auth/me", "/api/v1/watchlist", "/api/admin/console/commands/events"))
        assertThat(send("GET", path, token, null, null).statusCode()).as(status + " " + path).isEqualTo(401);
      assertThat(send("POST", records, token, null, command).statusCode()).isEqualTo(401);
    }
    assertThat(db.queryForObject("select count(*) from admin_commands", Long.class)).isEqualTo(commands);

    // The name may be taken by someone else later; the old token must not follow it.
    db.update("update accounts set status='ACTIVE', username=? where username=?", name + "2", name);
    assertThat(send("GET", "/api/auth/me", token, null, null).statusCode()).isEqualTo(401);
    db.update("delete from accounts where username=?", name + "2");
    assertThat(send("GET", "/api/auth/me", token, null, null).statusCode()).isEqualTo(401);
  }

  @Test void openEventStreamsEndWhenTheAccountLosesItsRights() throws Exception {
    for (String change : List.of("role_id=(select id from roles where code='USER')", "status='LOCKED'")) {
      String name = change.startsWith("role") ? "streamrole" : "streamlock";
      var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/admin/console/commands/events"))
          .header("Authorization", "Bearer " + signed(name, "ADMIN", Instant.now().plusSeconds(600))).build();
      var body = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
      UUID before = UUID.randomUUID(), after = UUID.randomUUID();
      Thread.sleep(1000);
      events.changed(before);
      org.springframework.test.util.ReflectionTestUtils.invokeMethod(events, "heartbeat");
      Thread.sleep(500);
      assertThat(body).isNotDone();
      db.update("update accounts set " + change + " where username=?", PREFIX + name);
      events.changed(after);
      var response = body.get(10, java.util.concurrent.TimeUnit.SECONDS);
      assertThat(response.body()).contains(before.toString()).doesNotContain(after.toString());
    }
  }

  @Test void unknownExchangesAndParametersAreRefused() {
    var listing = listing("EXC");
    for (String path : List.of("/api/v1/securities?", "/api/v1/market/screener?metric=ROE&", "/api/v1/market/overview?")) {
      var refused = send("GET", path + "exchange=NYSE", null, null, null);
      assertThat(refused.statusCode()).as(path).isEqualTo(400);
      assertThat(parse(refused).path("message").asText()).contains("[HNX, HOSE, OTC, OTHER, UPCOM]");
      assertThat(send("GET", path + "exchange=otc", null, null, null).statusCode()).as(path).isEqualTo(200);
    }
    var refused = send("GET", "/api/v1/securities/" + listing.symbol() + "/statements?asOf=2025-01-01", null, null, null);
    assertThat(refused.statusCode()).isEqualTo(400);
    assertThat(parse(refused).path("message").asText()).isEqualTo("Unknown query parameter: asOf");
    assertThat(send("GET", "/api/v1/securities/" + listing.symbol() + "/statements?exchange=HOSE&page=0&size=3", null, null, null).statusCode()).isEqualTo(200);
  }

  @Test void closedEventStreamsAreNotLoggedAsServerErrors(org.springframework.boot.test.system.CapturedOutput output) throws Exception {
    var request = "GET /api/admin/console/commands/events HTTP/1.1\r\nHost: 127.0.0.1\r\nAccept: text/event-stream\r\nAuthorization: Bearer "
        + signed("ADMIN", Instant.now().plusSeconds(600)) + "\r\n\r\n";
    for (int i = 0; i < 5; i++) {
      try (var socket = new java.net.Socket("127.0.0.1", port)) {
        socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
        assertThat(new String(socket.getInputStream().readNBytes(12), StandardCharsets.US_ASCII)).isEqualTo("HTTP/1.1 200");
        socket.setSoLinger(true, 0);
      }
    }
    for (int i = 0; i < 30; i++) {
      events.changed(UUID.randomUUID());
      Thread.sleep(100);
    }
    assertThat(output.getAll()).doesNotContain("Unhandled internal server exception", "Failure in @ExceptionHandler");
  }

  // ---- admin gap report ----
  @Test void gapsBelongToOneListingAndUnknownTypesAreRefused() throws Exception {
    var hose = listing("GAP");
    var hnx = listing("GAP", "HNX", PREFIX + " namesake", null);
    String admin = signed("ADMIN", Instant.now().plusSeconds(3600));
    var version = activated("MARKET_PRICE");
    UUID vnindex = db.queryForObject("select id from market_indices where code='VNINDEX'", UUID.class);
    for (String day : List.of("1995-06-12", "1995-06-13")) {
      db.update("insert into index_prices(market_index_id,data_source_id,data_version_id,price_timestamp,interval_code,close_value,is_canonical) values (?,?,?,?::timestamptz,'1d',1,true)",
          vnindex, VNDIRECT, version, day + "T08:00:00Z");
      db.update("insert into market_prices(security_id,data_source_id,data_version_id,price_timestamp,interval_code,close_price,is_canonical) values (?,?,?,?::timestamptz,'1d',10,true)",
          hose.id(), VNDIRECT, version, day + "T08:00:00Z");
    }
    try {
      String path = "/api/admin/financial-data/gaps?from=1995-06-12&to=1995-06-13&symbol=" + hose.symbol();
      assertThat(send("GET", path + "&type=PRICE", admin, null, null).statusCode()).isEqualTo(409);
      var complete = parse(send("GET", path + "&type=PRICE&exchange=HOSE", admin, null, null));
      assertThat(complete.path("exchange").asText()).isEqualTo("HOSE");
      assertThat(complete.path("missingCount").asInt()).isZero();
      var missing = parse(send("GET", path + "&exchange=hnx", admin, null, null));
      assertThat(missing.path("exchange").asText()).isEqualTo("HNX");
      assertThat(values(missing.path("gaps"), "date")).containsExactly("1995-06-12", "1995-06-13");
      assertThat(values(missing.path("gaps"), "exchange")).containsOnly("HNX");
      assertThat(send("GET", path + "&exchange=UPCOM", admin, null, null).statusCode()).isEqualTo(404);
      for (String type : List.of("INVENTED", "PRICES", "STATEMENTS", "STATEMENT:INVENTED")) {
        var refused = send("GET", path + "&exchange=HOSE&type=" + type, admin, null, null);
        assertThat(refused.statusCode()).as(type).isEqualTo(400);
        assertThat(parse(refused).path("message").asText()).contains(type.contains(":") ? "BALANCE_SHEET" : "METRIC, PRICE, STATEMENT");
      }
      for (String type : List.of("METRIC", "STATEMENT", "STATEMENT:BALANCE_SHEET", "statement"))
        assertThat(send("GET", path + "&exchange=HOSE&type=" + type, admin, null, null).statusCode()).as(type).isEqualTo(200);
      var single = listing("GAPONE", "HNX", PREFIX + " single", null);
      var quarters = parse(send("GET", "/api/admin/financial-data/gaps?type=STATEMENT&from=2026-01-01&to=2026-06-30&symbol=" + single.symbol(), admin, null, null));
      assertThat(quarters.path("exchange").asText()).isEqualTo("HNX");
      assertThat(quarters.path("gaps")).isNotEmpty();
      assertThat(values(quarters.path("gaps"), "exchange")).containsOnly("HNX");
    } finally {
      db.update("delete from index_prices where data_version_id=?", version);
    }
  }

  @Test void coverageRowsAreSeparatePerListing() throws Exception {
    var hose = listing("COV");
    var hnx = listing("COV", "HNX", PREFIX + " namesake", null);
    var version = activated("MARKET_PRICE");
    db.update("insert into market_prices(security_id,data_source_id,data_version_id,price_timestamp,interval_code,close_price,is_canonical) values (?,?,?,'2026-06-12T08:00:00Z','1d',10,true)",
        hose.id(), VNDIRECT, version);
    report(hose, "balance_sheet", "2026-Q2", Map.of("LIABILITIES", "60"));
    report(hnx, "balance_sheet", "2026-Q1", Map.of("LIABILITIES", "60"));
    report(hnx, "balance_sheet", "2026-Q2", Map.of("LIABILITIES", "60"));
    String admin = signed("ADMIN", Instant.now().plusSeconds(3600));
    var prices = parse(send("GET", "/api/admin/financial-data/quality/coverage", admin, null, null)).path("securities");
    assertThat(counts(prices, hose.symbol(), "daily_prices")).containsExactly("HNX=0", "HOSE=1");
    var statements = parse(send("GET", "/api/admin/financial-data/coverage", admin, null, null));
    assertThat(counts(statements, hose.symbol(), "canonical_statements")).containsExactly("HNX=2", "HOSE=1");
  }

  private static List<String> counts(JsonNode rows, String symbol, String field) {
    return StreamSupport.stream(rows.spliterator(), false).filter(row -> symbol.equals(row.path("symbol").asText()))
        .map(row -> row.path("exchange").asText() + "=" + row.path(field).asText()).toList();
  }

  @Test void ratiosAreCalculatedForTheChosenListing() throws Exception {
    var hose = listing("DUP");
    var hnx = listing("DUP", "HNX", PREFIX + " namesake", null);
    report(hnx, "balance_sheet", "2026-Q2", Map.of("LIABILITIES", "60", "OWNERS_EQUITY", "40"));
    String admin = signed("ADMIN", Instant.now().plusSeconds(3600)), path = "/api/admin/financial-data/metrics/recalculate";
    String body = "{\"symbol\":\"" + hnx.symbol() + "\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-09-30\"";
    assertThat(send("POST", path, admin, null, body + "}").statusCode()).isEqualTo(409);
    var result = send("POST", path, admin, null, body + ",\"exchange\":\"HNX\"}");
    assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
    assertThat(parse(result).path("sourceStatements").asInt()).isEqualTo(1);
    number(only(get("/api/v1/securities/" + hnx.symbol() + "/metrics?exchange=HNX&codes=LIABILITIES_TO_EQUITY").path("items")).path("value"), "1.5");
    assertThat(get("/api/v1/securities/" + hose.symbol() + "/metrics?exchange=HOSE").path("items")).isEmpty();
  }

  @Test void commandEventStreamOpensOnlyForAdmins() throws Exception {
    var uri = URI.create("http://127.0.0.1:" + port + "/api/admin/console/commands/events");
    for (var credential : Map.of("wrong", 401, signed("USER", Instant.now().plusSeconds(600)), 403).entrySet()) {
      var response = http.send(HttpRequest.newBuilder(uri).header("Accept", "text/event-stream").header("Authorization", "Bearer " + credential.getKey())
          .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
      assertThat(response.statusCode()).isEqualTo(credential.getValue());
      assertThat(response.body()).doesNotContain("connected", "command-changed");
    }
    var stream = http.send(HttpRequest.newBuilder(uri).header("Accept", "text/event-stream")
        .header("Authorization", "Bearer " + signed("ADMIN", Instant.now().plusSeconds(600))).build(), HttpResponse.BodyHandlers.ofInputStream());
    try (var body = stream.body()) {
      assertThat(stream.statusCode()).isEqualTo(200);
      assertThat(new String(body.readNBytes(10), StandardCharsets.UTF_8)).startsWith(":connected");
    }
  }

  // ---- watchlist ----
  private static Set<String> keys(JsonNode response) {
    return StreamSupport.stream(response.path("items").spliterator(), false)
        .map(item -> item.path("exchange").asText() + ":" + item.path("symbol").asText()).collect(Collectors.toCollection(TreeSet::new));
  }

  @Test void concurrentGuestChangesKeepEveryItem() throws Exception {
    try (var pool = java.util.concurrent.Executors.newFixedThreadPool(16)) {
      for (int round = 0; round < 5; round++) {
        String guest = UUID.randomUUID().toString();
        try {
          assertThat(send("POST", "/api/v1/watchlist/import", null, guest,
              "{\"items\":[{\"symbol\":\"OLD0\",\"exchange\":\"HOSE\"},{\"symbol\":\"OLD1\",\"exchange\":\"HOSE\"},{\"symbol\":\"KEEP\",\"exchange\":\"HNX\"}]}").statusCode()).isEqualTo(200);
          var calls = new ArrayList<java.util.concurrent.Callable<Integer>>();
          for (int i = 0; i < 14; i++) {
            String item = "{\"symbol\":\"C" + i + "\",\"exchange\":\"HOSE\"}";
            calls.add(() -> send("POST", "/api/v1/watchlist/items", null, guest, item).statusCode());
          }
          for (int i = 0; i < 2; i++) {
            String symbol = "OLD" + i;
            calls.add(() -> send("DELETE", "/api/v1/watchlist/items?exchange=HOSE&symbol=" + symbol, null, guest, null).statusCode());
          }
          for (var call : pool.invokeAll(calls)) assertThat(call.get()).isEqualTo(200);
          var expected = IntStream.range(0, 14).mapToObj(i -> "HOSE:C" + i).collect(Collectors.toCollection(TreeSet::new));
          expected.add("HNX:KEEP");
          assertThat(keys(parse(send("GET", "/api/v1/watchlist", null, guest, null)))).isEqualTo(expected);
          assertThat(redis.getExpire(GUEST + guest)).isBetween(7 * 86_400L - 60, 7 * 86_400L);
        } finally {
          redis.delete(GUEST + guest);
        }
      }
      // Only one of ten competing additions fits next to 99 stored symbols.
      String full = UUID.randomUUID().toString();
      try {
        String items = IntStream.range(0, 99).mapToObj(i -> "{\"symbol\":\"F" + i + "\",\"exchange\":\"HOSE\"}").collect(Collectors.joining(","));
        assertThat(send("POST", "/api/v1/watchlist/import", null, full, "{\"items\":[" + items + "]}").statusCode()).isEqualTo(200);
        var calls = IntStream.range(0, 10).mapToObj(i -> (java.util.concurrent.Callable<Integer>) () -> send("POST", "/api/v1/watchlist/items", null, full,
            "{\"symbol\":\"N" + i + "\",\"exchange\":\"HOSE\"}").statusCode()).toList();
        var statuses = new ArrayList<Integer>();
        for (var call : pool.invokeAll(calls)) statuses.add(call.get());
        assertThat(statuses).containsOnly(200, 422).containsOnlyOnce(200);
        assertThat(keys(parse(send("GET", "/api/v1/watchlist", null, full, null)))).hasSize(100);
      } finally {
        redis.delete(GUEST + full);
      }
    }
  }

  @Test void mergeOverCapacityIsAllOrNothingAndRetryKeepsTheExactUnion() {
    String username = PREFIX + "user";
    var registered = send("POST", "/api/auth/register", null, null,
        "{\"username\":\"" + username + "\",\"password\":\"fixture-" + UUID.randomUUID() + "\"}");
    assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
    String token = parse(registered).path("accessToken").asText();
    UUID account = db.queryForObject("select id from accounts where username=?", UUID.class, username);
    var original = IntStream.range(0, 99).mapToObj("W%03d"::formatted).toList();
    String items = original.stream().map(s -> "{\"symbol\":\"" + s + "\",\"exchange\":\"HOSE\"}").collect(Collectors.joining(","));
    assertThat(send("POST", "/api/v1/watchlist/import", token, null, "{\"items\":[" + items + "]}").statusCode()).isEqualTo(200);

    String guest = null;
    for (String symbol : List.of("NEWB", "W000", "NEWC")) {
      var added = send("POST", "/api/v1/watchlist/items", null, guest, "{\"symbol\":\"" + symbol + "\",\"exchange\":\"HOSE\"}");
      assertThat(added.statusCode()).isEqualTo(200);
      guest = added.headers().firstValue("set-cookie").orElseThrow().split("[=;]")[1];
    }
    try {
      String snapshot = redis.opsForValue().get(GUEST + guest);
      var stored = "select id::text||exchange||symbol||created_at from user_watchlist_items where account_id=? order by id";
      var before = db.queryForList(stored, String.class, account);
      assertThat(before).hasSize(99);
      var full = send("POST", "/api/v1/watchlist/merge", token, guest, null);
      assertThat(full.statusCode()).isEqualTo(409);
      assertThat(full.headers().firstValue("set-cookie")).isEmpty();
      assertThat(parse(full).path("message").asText()).contains("Merge not applied");
      assertThat(db.queryForList(stored, String.class, account)).isEqualTo(before);
      assertThat(redis.opsForValue().get(GUEST + guest)).isEqualTo(snapshot);
      assertThat(keys(parse(send("GET", "/api/v1/watchlist", null, guest, null)))).containsExactly("HOSE:NEWB", "HOSE:NEWC", "HOSE:W000");

      assertThat(send("DELETE", "/api/v1/watchlist/items?symbol=W050&exchange=HOSE", token, null, null).statusCode()).isEqualTo(200);
      var merged = send("POST", "/api/v1/watchlist/merge", token, guest, null);
      assertThat(merged.statusCode()).as(merged.body()).isEqualTo(200);
      assertThat(merged.headers().firstValue("set-cookie").orElse("")).contains("Max-Age=0");
      var expected = original.stream().filter(s -> !s.equals("W050")).map(s -> "HOSE:" + s).collect(Collectors.toCollection(TreeSet::new));
      expected.addAll(List.of("HOSE:NEWB", "HOSE:NEWC"));
      assertThat(expected).hasSize(100);
      assertThat(keys(parse(merged))).isEqualTo(expected);
      assertThat(db.queryForList("select exchange||':'||symbol from user_watchlist_items where account_id=?", String.class, account))
          .containsExactlyInAnyOrderElementsOf(expected);
      assertThat(redis.hasKey(GUEST + guest)).isFalse();
      var again = send("POST", "/api/v1/watchlist/merge", token, guest, null);
      assertThat(keys(parse(again))).isEqualTo(expected);
    } finally {
      redis.delete(GUEST + guest);
    }
  }
}
