package com.hethongdata.taichinh.service.user;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.repository.jpa.user.UserFinancialQueryRepository;
import com.hethongdata.taichinh.repository.jpa.user.UserMarketQueryRepository;
import com.hethongdata.taichinh.repository.jpa.user.UserNewsQueryRepository;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import com.hethongdata.taichinh.repository.jpa.user.UserSecurityQueryRepository;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Reads run against real PostgreSQL; all fixture rows and defaults are confined to this schema. */
@EnabledIfEnvironmentVariable(named="DATA_ENRICHMENT_TEST_DB",matches="1")
class UserApiIsolatedIntegrationTests {
  static final String SCHEMA="user_api_test_"+UUID.randomUUID().toString().replace("-","");

  @EnableJpaRepositories(basePackageClasses = UserSecurityQueryRepository.class)
  static class UserRepositories {
    @org.springframework.context.annotation.Bean
    org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean entityManagerFactory() {
      var factory = new org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean();
      factory.setDataSource(db.getDataSource());
      factory.setPackagesToScan("com.hethongdata.taichinh.entity");
      factory.setJpaVendorAdapter(new org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter());
      return factory;
    }

    @org.springframework.context.annotation.Bean
    JpaTransactionManager transactionManager(jakarta.persistence.EntityManagerFactory factory) {
      return new JpaTransactionManager(factory);
    }
  }

  static AnnotationConfigApplicationContext context;
  static JdbcTemplate admin,db;static UserReadSupport read;static UserSecurityService securities;static UserFinancialService financial;static UserMarketService market;
  static final UUID COMPANY=UUID.randomUUID(),SECURITY=UUID.randomUUID(),VERSION=UUID.randomUUID(),REJECTED=UUID.randomUUID();
  static final UUID INDEX=UUID.randomUUID(),MACRO=UUID.randomUUID();
  static final UUID PERIOD=UUID.randomUUID(),REPORT=UUID.randomUUID(),OLD_REPORT=UUID.randomUUID();
  static final UUID ARTICLE=UUID.randomUUID(),HIDDEN_ARTICLE=UUID.randomUUID(),RAW=UUID.randomUUID(),NEWS_RUN=UUID.randomUUID();
  static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules();
  @BeforeAll static void setup() throws Exception {
    var props=new Properties();try(var r=Files.newBufferedReader(Path.of(System.getProperty("financial.test.config","application-local.properties")))) {props.load(r);}
    String url=props.getProperty("spring.datasource.url"),user=props.getProperty("spring.datasource.username"),password=props.getProperty("spring.datasource.password");
    admin=new JdbcTemplate(new DriverManagerDataSource(url,user,password));admin.execute("create schema "+SCHEMA);
    String scoped=url.contains("currentSchema=")?url.replaceAll("currentSchema=[^&]+","currentSchema="+SCHEMA):url+(url.contains("?")?"&":"?")+"currentSchema="+SCHEMA;
    db=new JdbcTemplate(new DriverManagerDataSource(scoped,user,password));assertThat(db.queryForObject("select current_schema()",String.class)).isEqualTo(SCHEMA);
    for(String table:List.of("companies","securities","data_sources","data_versions","raw_payloads","market_prices","market_indices","index_prices","security_index_memberships","financial_periods","financial_statements","financial_statement_items","financial_metrics","metric_definitions","macro_series","macro_observations","news_articles","news_article_companies","security_foreign_observations","security_reference_observations")) {
      db.execute("create table "+table+" (like public."+table+" including defaults including constraints)");
      // Never advance a sequence belonging to public, even if a future fixture omits an explicit ID.
      var defaults=db.queryForList("select column_name from information_schema.columns where table_schema=? and table_name=? and column_default like 'nextval%'",String.class,SCHEMA,table);
      for(String column:defaults) {String seq="fixture_"+table+"_"+column;db.execute("create sequence "+seq);db.execute("alter table "+table+" alter column "+column+" set default nextval('"+SCHEMA+"."+seq+"')");}
    }
    db.update("insert into companies(id,legal_name,short_name,is_active) values (?,'Fixture Company','Fixture',true)",COMPANY);
    db.update("insert into securities(id,company_id,symbol,exchange,currency,is_active,shares_outstanding) values (?,?,'ZZTEST','HOSE','VND',true,9007199254740993)",SECURITY,COMPANY);
    db.update("insert into data_sources(id,code,name,source_type) values (1,'FIXTURE','Fixture source','API')");
    db.update("insert into data_versions(id,data_domain,version_code,status) values (?,'MARKET_PRICE','FIXTURE','ACTIVATED'),(?,'MARKET_PRICE','REJECTED','REJECTED')",VERSION,REJECTED);
    db.update("insert into market_prices(id,security_id,data_source_id,data_version_id,price_timestamp,interval_code,close_price,is_canonical,price_basis) values (1,?,1,?,'2026-10-01T08:00:00Z','1d',100,true,'UNADJUSTED'),(2,?,1,?,'2026-10-02T08:00:00Z','1d',110,true,'UNADJUSTED'),(3,?,1,?,'2026-10-02T09:00:00Z','snapshot',999,true,'UNKNOWN'),(4,?,1,?,'2026-10-02T10:00:00Z','1d',777,true,'UNADJUSTED')",SECURITY,VERSION,SECURITY,VERSION,SECURITY,VERSION,SECURITY,REJECTED);
    db.update("insert into market_indices(id,code,name,is_active) values (?,'ZZINDEX','Fixture index',true)",INDEX);
    db.update("insert into index_prices(id,market_index_id,data_source_id,data_version_id,price_timestamp,interval_code,close_value,is_canonical) values (1,?,1,?,'2026-10-01T08:00:00Z','1d',1234,true)",INDEX,VERSION);
    db.update("insert into security_index_memberships(id,market_index_id,security_id,effective_from,effective_to) values (?,?,?,'2026-10-01','2026-10-02')",UUID.randomUUID(),INDEX,SECURITY);
    db.update("insert into macro_series(id,data_source_id,code,name,is_active,unit) values (?,1,'ZZMACRO','Fixture series',true,'%')",MACRO);
    db.update("insert into macro_observations(id,macro_series_id,observation_date,value,data_version_id) values (1,?,'2025-01-01',1.23456789,?),(2,?,'2026-01-01',999,?)",MACRO,VERSION,MACRO,REJECTED);
    db.update("insert into financial_periods(id,fiscal_year,period_type,start_date,end_date) values (?,2025,'FY','2025-01-01','2025-12-31')",PERIOD);
    db.update("insert into financial_statements(id,company_id,financial_period_id,statement_type,data_source_id,data_version_id,is_current,is_canonical,report_scope,period_basis) values (?,?,?,'BALANCE_SHEET',1,?,true,true,'UNKNOWN','POINT_IN_TIME'),(?,?,?,'BALANCE_SHEET',1,?,false,false,'UNKNOWN','POINT_IN_TIME')",REPORT,COMPANY,PERIOD,VERSION,OLD_REPORT,COMPANY,PERIOD,VERSION);
    db.update("insert into financial_statement_items(id,financial_statement_id,item_code,item_name,value,unit) values (?,?,'TOTAL_ASSETS','Fixture assets',9007199254740993,'VND')",UUID.randomUUID(),REPORT);
    db.update("insert into metric_definitions(id,code,name,category,unit) values (1,'ZZMETRIC','Fixture metric','PROFITABILITY','%')");
    db.update("insert into financial_metrics(id,company_id,security_id,metric_definition_id,as_of_date,value,data_version_id,is_derived,is_canonical,quality_status) values (?,?,?,1,'2026-01-01',1.25,?,false,true,'VALID'),(?,?,?,1,'2026-02-01',2.5,null,true,true,'VALID'),(?,?,?,1,'2026-03-01',999,?,false,true,'REJECTED')",UUID.randomUUID(),COMPANY,SECURITY,VERSION,UUID.randomUUID(),COMPANY,SECURITY,UUID.randomUUID(),COMPANY,SECURITY,REJECTED);
    db.update("update data_versions set ingestion_run_id=? where id=?",NEWS_RUN,VERSION);
    db.update("insert into raw_payloads(id,ingestion_run_id,data_source_id,entity_type,checksum_sha256,fetched_at,created_at) values (?,?,1,'NEWS_DATA',repeat('a',64),now(),now())",RAW,NEWS_RUN);
    db.update("insert into news_articles(id,data_source_id,raw_payload_id,title,canonical_url,dedup_status,is_deleted_source,published_at,crawled_at) values (?,1,?,'Fixture link-only article','https://example.org/article','UNIQUE',false,null,'2026-10-01T00:00:00Z'),(?,1,null,'Hidden unpublished article','https://example.org/hidden','UNIQUE',false,'2026-10-01',now())",ARTICLE,RAW,HIDDEN_ARTICLE);
    db.update("insert into news_article_companies(id,news_article_id,company_id,security_id,match_method,match_evidence) values (?,?,?,?,'RULE','{\"kind\":\"source_job\"}'::jsonb)",UUID.randomUUID(),ARTICLE,COMPANY,SECURITY);
    context = new AnnotationConfigApplicationContext(UserRepositories.class);
    var securitiesRepo = context.getBean(UserSecurityQueryRepository.class);
    read = new UserReadSupport(securitiesRepo, JSON);
    financial = new UserFinancialService(context.getBean(UserFinancialQueryRepository.class), read);
    market = new UserMarketService(context.getBean(UserMarketQueryRepository.class), read);
    securities = new UserSecurityService(securitiesRepo, read, market, financial, null);
  }
  @AfterAll static void cleanup() {if (context != null) context.close(); if(admin!=null&&SCHEMA.matches("user_api_test_[a-f0-9]{32}"))admin.execute("drop schema "+SCHEMA+" cascade");}
  @Test void userRepositoriesUseMappedEntities() {
    var repo = context.getBean(UserSecurityQueryRepository.class);
    assertThat(repo.existsById(SECURITY)).isTrue();
    assertThat(repo.findCompanyRow(COMPANY)).containsKeys("website", "companyCode", "legalName");
    assertThat(context.getBean(UserFinancialQueryRepository.class).existsById(REPORT)).isTrue();
    assertThat(context.getBean(UserMarketQueryRepository.class).existsById(1L)).isTrue();
    assertThat(context.getBean(UserNewsQueryRepository.class).existsById(ARTICLE)).isTrue();
  }

  @Test void masterSearchAndDecimalEncodingArePublicProjections() throws Exception {
    var page=securities.securities("zztest",null,true,0,1);assertThat(page.total()).isEqualTo(1);assertThat(page.hasNext()).isFalse();
    assertThat(page.items().getFirst().get("sharesOutstanding")).isInstanceOf(String.class);
    assertThat(new java.math.BigDecimal(page.items().getFirst().get("sharesOutstanding").toString())).isEqualByComparingTo("9007199254740993");
    String payload=JSON.writeValueAsString(securities.detail("zztest","hose"));assertThat(payload).contains("companyName","legalName").doesNotContain("base_url","request_payload","tax_code");
    assertThat(securities.securities("%",null,true,0,25).items()).isEmpty();
    assertThatThrownBy(()->securities.securities(null,null,true,0,101)).isInstanceOf(UserReadSupport.InvalidPaginationException.class);
  }
  @Test void ambiguousSymbolNeedsExchangeAndUnknownCompanyIs404() {
    UUID other=UUID.randomUUID();db.update("insert into securities(id,company_id,symbol,exchange,is_active) values (?,?,'ZZTEST','HNX',true)",other,COMPANY);
    try {assertThatThrownBy(()->read.resolve("ZZTEST",null)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class).hasMessageContaining("409");assertThat(read.resolve("ZZTEST","HNX").get("id")).isEqualTo(other.toString());}
    finally {db.update("delete from securities where id=?",other);}
    assertThatThrownBy(()->securities.company(UUID.randomUUID())).hasMessageContaining("404");
  }
  @Test void dailyChartExcludesSnapshotsAndRejectedVersionsAndKeepsPagingOrder() {
    var service=market;
    var result=service.prices("ZZTEST","HOSE","1d",java.time.LocalDate.parse("2026-10-01"),java.time.LocalDate.parse("2026-10-02"),0,1);
    assertThat(result.total()).isEqualTo(2);assertThat(result.hasNext()).isTrue();assertThat(result.items().getFirst().get("tradingDate")).isEqualTo("2026-10-01");
    assertThat(result.items().getFirst().get("currency")).isEqualTo("VND");assertThat(result.items().getFirst().get("volumeUnit")).isEqualTo("SHARES");
    var next=service.prices("ZZTEST","HOSE","1d",java.time.LocalDate.parse("2026-10-01"),java.time.LocalDate.parse("2026-10-02"),1,1);
    assertThat(next.items().getFirst().get("tradingDate")).isEqualTo("2026-10-02");assertThat(next.hasNext()).isFalse();
    var quote=service.latest("ZZTEST","HOSE").data();assertThat(quote.get("daily").toString()).contains("110");assertThat(quote.get("snapshot").toString()).contains("999");
  }
  @Test void pricePageKeepsExactTotalsForShortEmptyAndOutOfRangePages() {
    var from = java.time.LocalDate.parse("2026-10-01");
    var to = java.time.LocalDate.parse("2026-10-02");
    var shortPage = market.prices("ZZTEST", "HOSE", "1d", from, to, 0, 500);
    assertThat(shortPage.items()).hasSize(2);
    assertThat(shortPage.total()).isEqualTo(2);
    assertThat(shortPage.hasNext()).isFalse();
    var beyondLast = market.prices("ZZTEST", "HOSE", "1d", from, to, 3, 1);
    assertThat(beyondLast.items()).isEmpty();
    assertThat(beyondLast.total()).isEqualTo(2);
    assertThat(beyondLast.hasNext()).isFalse();
    var empty = market.indexPrices("ZZINDEX", to, to, 0, 500);
    assertThat(empty.items()).isEmpty();
    assertThat(empty.total()).isZero();
    assertThat(empty.hasNext()).isFalse();
  }

  @Test void observationLineageUsesExactVisibleRowAndDoesNotExposeRawInputs() throws Exception {
    var service=market;
    db.update("update market_prices set raw_payload_id=? where id=1",RAW);
    db.update("update raw_payloads set source_url='https://example.org/path?token=hidden' where id=?",RAW);
    try {
      var price=service.priceLineage("ZZTEST","HOSE",1).data();
      assertThat(price.get("id")).isEqualTo("1");assertThat(price.get("sourceUrl")).isNull();
      assertThat(price.get("tradingDate")).isEqualTo("2026-10-01");
      assertThatThrownBy(()->service.priceLineage("ZZTEST","HOSE",4)).hasMessageContaining("404");
      assertThatThrownBy(()->service.priceLineage("ZZTEST","HOSE",-1)).isInstanceOf(IllegalArgumentException.class);
      UUID provider=db.queryForObject("select id from financial_metrics where not is_derived and quality_status='VALID'",UUID.class);
      UUID derived=db.queryForObject("select id from financial_metrics where is_derived",UUID.class);
      UUID rejected=db.queryForObject("select id from financial_metrics where quality_status='REJECTED'",UUID.class);
      assertThat(financial.metricLineage("ZZTEST","HOSE",provider).data().get("origin")).isEqualTo("PROVIDER");
      assertThat(financial.metricLineage("ZZTEST","HOSE",derived).data()).containsEntry("origin","DERIVED").containsEntry("versionId",null);
      assertThatThrownBy(()->financial.metricLineage("ZZTEST","HOSE",rejected)).hasMessageContaining("404");
      assertThatThrownBy(()->financial.metricLineage("ZZTEST","HOSE",UUID.randomUUID())).hasMessageContaining("404");
      assertThat(JSON.writeValueAsString(financial.metricLineage("ZZTEST","HOSE",provider))).doesNotContain("input_snapshot","raw_payload","request_headers","hidden");
      UUID otherCompany=UUID.randomUUID(),otherSecurity=UUID.randomUUID();
      db.update("insert into companies(id,legal_name,is_active) values (?,'Other',true)",otherCompany);
      db.update("insert into securities(id,company_id,symbol,exchange,is_active) values (?,?,'ZZOTHER','HOSE',true)",otherSecurity,otherCompany);
      try {
        assertThatThrownBy(()->service.priceLineage("ZZOTHER","HOSE",1)).hasMessageContaining("404");
        assertThatThrownBy(()->financial.metricLineage("ZZOTHER","HOSE",provider)).hasMessageContaining("404");
      } finally {db.update("delete from securities where id=?",otherSecurity);db.update("delete from companies where id=?",otherCompany);}
    } finally {db.update("update market_prices set raw_payload_id=null where id=1");db.update("update raw_payloads set source_url=null where id=?",RAW);}
  }
  @Test void marketBreadthUsesOnlyDailyComparableTrackedPrices() {
    var result=market.overview("HOSE",java.time.LocalDate.parse("2026-10-02")).data();
    assertThat(result.get("latestStoredTradingDate")).isEqualTo("2026-10-02");
    assertThat(((Map<?,?>)result.get("breadth")).get("rising")).isEqualTo(1);
    assertThat(result.get("securities").toString()).contains("10.00000000").doesNotContain("999","777");
    assertThat(result.get("indices").toString()).contains("ZZINDEX","1234");assertThat(result.get("indicesTruncated")).isEqualTo(false);
  }
  @Test void membersAcceptUpToFiveHundredRows() {
    var date = java.time.LocalDate.parse("2026-10-01");
    for (int size : List.of(200, 500)) {
      var page = market.members("ZZINDEX", date, 0, size);
      assertThat(page.size()).isEqualTo(size);
      assertThat(page.items()).hasSize(1);
      assertThat(market.members("ZZINDEX", date, 1, size).items()).isEmpty();
    }
    assertThatThrownBy(() -> market.members("ZZINDEX", date, 0, 501))
        .isInstanceOf(UserReadSupport.InvalidPaginationException.class);
  }

  @Test void trendsKeepNewestPublishedPointsInChartOrder() {
    UUID extra = UUID.randomUUID();
    var today = java.time.LocalDate.now(UserReadSupport.ZONE);
    try {
      db.update("insert into macro_series(id,data_source_id,code,name,is_active,unit) values (?,1,'ZZTREND','Test',true,'%')", extra);
      db.update("""
          insert into macro_observations(id,macro_series_id,observation_date,value,data_version_id)
          select 1000+i, ?, cast(? as date)-i, i, case when i=0 then ? else ? end
          from generate_series(0, 510) i
          """, extra, today, REJECTED, VERSION);
      var series = market.macroSeries(0, 25).items();
      var row = series.stream().filter(r -> extra.toString().equals(r.get("id"))).findFirst().orElseThrow();
      var trend = JSON.valueToTree(row.get("trend"));
      assertThat(trend.size()).isEqualTo(120);
      assertThat(trend.get(0).get("date").asText()).isEqualTo(today.minusDays(120).toString());
      assertThat(trend.get(119).get("date").asText()).isEqualTo(today.minusDays(1).toString());
      assertThat(trend.get(119).get("value").isTextual()).isTrue();
      assertThat(trend.get(119).has("seriesId")).isFalse();
    } finally {
      db.update("delete from macro_observations where macro_series_id=?", extra);
      db.update("delete from macro_series where id=?", extra);
    }
  }

  @Test void indexMembershipEndIsExclusiveAndMacroRejectsUnpublishedVersions() {
    var service=market;
    assertThat(service.indices(0,25).items()).hasSize(1);
    assertThat(service.indexPrices("ZZINDEX",java.time.LocalDate.parse("2026-10-01"),java.time.LocalDate.parse("2026-10-02"),0,25).items()).hasSize(1);
    assertThat(service.members("ZZINDEX",java.time.LocalDate.parse("2026-10-01"),0,25).items()).hasSize(1);
    assertThat(service.members("ZZINDEX",java.time.LocalDate.parse("2026-10-02"),0,25).items()).isEmpty();
    assertThat(service.macroSeries(0,25).items()).hasSize(1);
    var observations=service.macro(MACRO,java.time.LocalDate.parse("2025-01-01"),java.time.LocalDate.parse("2026-01-01"),0,25);
    assertThat(observations.items()).hasSize(1);assertThat(new java.math.BigDecimal(observations.items().getFirst().get("value").toString())).isEqualByComparingTo("1.23456789");
    assertThatThrownBy(()->service.macro(UUID.randomUUID(),null,null,0,25)).hasMessageContaining("404");
  }
  @Test void financialReportsExposeCurrentCanonicalVersionAndStoredUnitsOnly() {
    var service=financial;
    var reports=service.statements("ZZTEST","HOSE","BALANCE_SHEET","FY",null,null,0,25);
    assertThat(reports.items()).hasSize(1);assertThat(reports.items().getFirst().get("id")).isEqualTo(REPORT.toString());
    assertThat(reports.items().getFirst().get("publishedAt")).isNull();
    var detail=service.statement("ZZTEST","HOSE",REPORT).data();assertThat(detail.get("reportScope")).isEqualTo("UNKNOWN");
    assertThat(detail.get("items").toString()).contains("9007199254740993","unit=VND");
    assertThatThrownBy(()->service.statement("ZZTEST","HOSE",OLD_REPORT)).hasMessageContaining("404");
  }
  @Test void optionalFiltersAndPageCountsUseTheSameCriteria() {
    var first = financial.metrics("ZZTEST", "HOSE", null, null, null, null, null, 0, 1);
    assertThat(first.total()).isEqualTo(2);
    assertThat(first.hasNext()).isTrue();
    var filtered = financial.metrics("ZZTEST", "HOSE", "ZZMETRIC,OTHER", "PROVIDER", null, null, null, 0, 1);
    assertThat(filtered.total()).isEqualTo(1);
    assertThat(filtered.hasNext()).isFalse();
    var reports = financial.statements("ZZTEST", "HOSE", null, null, null, null, 0, 1);
    assertThat(reports.total()).isEqualTo(1);
    var news = new UserNewsService(context.getBean(UserNewsQueryRepository.class), read, null, null);
    assertThat(news.news(null, null, null, null, null, 0, 1).total()).isEqualTo(1);
    assertThat(news.news("ZZTEST", "HOSE", "Fixture", null, null, 0, 1).total()).isEqualTo(1);
    var screen = financial.screen("ZZTEST", null, null, "ZZMETRIC", "PROVIDER",
        java.time.LocalDate.parse("2026-03-01"), "1", "2", "METRIC_ASC", 0, 1);
    assertThat(screen.total()).isEqualTo(1);
  }

  @Test void canonicalMetricsRetainOriginAndNeverPublishRejectedValues() {
    var service=financial;
    assertThat(service.definitions(0,25).items()).hasSize(1);
    var all=service.metrics("ZZTEST","HOSE","ZZMETRIC",null,null,null,null,0,25);
    assertThat(all.items()).hasSize(2);assertThat(all.items().toString()).doesNotContain("value=999");
    assertThat(service.metrics("ZZTEST","HOSE",null,"DERIVED",null,null,null,0,25).items()).hasSize(1);
    assertThat(service.metrics("ZZTEST","HOSE",null,"PROVIDER",null,null,null,0,25).items()).hasSize(1);
    assertThatThrownBy(()->service.statements("ZZTEST","HOSE","INVENTED",null,null,null,0,25)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(()->service.metrics("ZZTEST","HOSE",null,"BAD",null,null,null,0,25)).isInstanceOf(IllegalArgumentException.class);
  }
  @Test void newsKeepsUrlOnlySourcesAndRejectsUnpublishedOrWrongDateArticles() {
    var newsRepo = context.getBean(UserNewsQueryRepository.class);
    var service=new UserNewsService(newsRepo,read,null,null);
    var all=service.news("ZZTEST","HOSE",null,null,null,0,25);assertThat(all.items()).hasSize(1);
    assertThat(all.items().getFirst().get("hasContent")).isEqualTo(false);assertThat(all.items().getFirst().get("url")).isEqualTo("https://example.org/article");
    assertThat(service.news(null,null,null,java.time.LocalDate.parse("2026-10-01"),java.time.LocalDate.parse("2026-10-01"),0,25).items()).isEmpty();
    var detail=service.detail(ARTICLE).data();assertThat(detail.get("contentText")).isNull();assertThat(detail.get("publishedAt")).isNull();assertThat(detail.get("companies").toString()).contains("SOURCE_JOB");
    assertThatThrownBy(()->service.detail(HIDDEN_ARTICLE)).hasMessageContaining("404");
  }
  @Test void supplementarySourcesKeepNullVolumesAndSeparateObservationAndEffectiveDates() throws Exception {
    UUID foreign=UUID.randomUUID(),hidden=UUID.randomUUID(),reference=UUID.randomUUID();
    db.update("insert into security_foreign_observations(id,security_id,trading_date,data_source_id,raw_payload_id,data_version_id,buy_volume,sell_volume,source_observed_at,source_record,is_canonical) values (?,?,'2026-10-01',1,?,?,null,99,now(),'{}',true),(?,?,'2026-10-02',1,?,?,999,999,now(),'{}',true)",foreign,SECURITY,RAW,VERSION,hidden,SECURITY,RAW,REJECTED);
    db.update("insert into security_reference_observations(id,security_id,data_source_id,raw_payload_id,data_version_id,observed_at,source_effective_at,outstanding_shares,source_record) values (?,?,1,?,?,'2026-09-30T18:00:00Z',null,9007199254740993,'{\"private\":\"hidden\"}')",reference,SECURITY,RAW,VERSION);
    try {
      var service=market;var from=java.time.LocalDate.parse("2026-10-01");
      var trades=service.foreign("ZZTEST","HOSE",from,from.plusDays(1),0,25);assertThat(trades.items()).hasSize(1);assertThat(trades.items().getFirst().get("buyVolume")).isNull();
      var refs=service.reference("ZZTEST","HOSE",from,from,0,25);assertThat(refs.items()).hasSize(1);assertThat(refs.items().getFirst().get("sourceEffectiveAt")).isNull();assertThat(JSON.writeValueAsString(refs)).doesNotContain("private","hidden");
      assertThat(securities.companies("fixture",true,0,25).items()).hasSize(1);
    }finally {db.update("delete from security_foreign_observations where id in (?,?)",foreign,hidden);db.update("delete from security_reference_observations where id=?",reference);}
  }
  @Test void comparisonSelectsOriginAndAsOfAndDoesNotChooseAmbiguousCanonicalMetrics() {
    var service=financial;var date=java.time.LocalDate.parse("2026-03-01");
    var provider=service.screen(null,"HOSE",null,"ZZMETRIC","PROVIDER",date,"1","2","METRIC_DESC",0,25);
    assertThat(provider.items()).hasSize(1);assertThat(provider.items().getFirst().get("asOfDate")).isEqualTo("2026-01-01");
    assertThat(provider.items().getFirst().get("derived")).isEqualTo(false);
    assertThat(new java.math.BigDecimal(provider.items().getFirst().get("value").toString())).isEqualByComparingTo("1.25");
    var comparison=service.compare("ZZTEST","HOSE","ZZMETRIC,UNKNOWN","DERIVED",date).data();
    assertThat(comparison.get("securities").toString()).contains("2026-02-01","AVAILABLE");assertThat(comparison.get("unknownCodes")).isEqualTo(List.of("UNKNOWN"));
    UUID tie=UUID.randomUUID();db.update("insert into financial_metrics(id,company_id,security_id,metric_definition_id,as_of_date,value,data_version_id,is_derived,is_canonical,quality_status) values (?,?,?,1,'2026-01-01',8,?,false,true,'VALID')",tie,COMPANY,SECURITY,VERSION);
    try {
      var tied=service.screen(null,"HOSE",null,"ZZMETRIC","PROVIDER",date,null,null,"SYMBOL",0,25).items().getFirst();
      assertThat(tied.get("metricState")).isEqualTo("AMBIGUOUS");assertThat(tied.get("value")).isNull();
      assertThat(service.screen(null,"HOSE",null,"ZZMETRIC","PROVIDER",date,"1",null,"SYMBOL",0,25).items()).isEmpty();
    } finally {db.update("delete from financial_metrics where id=?",tie);}
    assertThatThrownBy(()->service.screen(null,null,null,null,"PROVIDER",date,"1",null,"SYMBOL",0,25)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(()->service.screen(null,null,null,"ZZMETRIC","PROVIDER",date,"1e99999999",null,"SYMBOL",0,25)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(()->service.screen(null,null,null,"ZZMETRIC","PROVIDER",date,null,null,"value;drop",0,25)).isInstanceOf(IllegalArgumentException.class);
  }
  @Test void financialMatrixKeepsScopeAndMissingValuesSeparate() {
    var service=financial;
    var result=service.matrix("ZZTEST","HOSE","BALANCE_SHEET","FY",null,"TOTAL_ASSETS,MISSING",null,null,12).data();
    assertThat(result.get("periods").toString()).contains("2025-12-31");
    assertThat(result.get("series").toString()).contains("9007199254740993","UNKNOWN","POINT_IN_TIME");
    assertThat(result.get("missingCodes")).isEqualTo(List.of("MISSING"));
    assertThat(service.items("ZZTEST","HOSE","BALANCE_SHEET",0,25).items()).hasSize(1);
    assertThat(service.matrix("ZZTEST","HOSE","BALANCE_SHEET","QUARTER",null,"TOTAL_ASSETS",null,null,12).data().get("series")).isEqualTo(List.of());
    UUID separate=UUID.randomUUID();
    db.update("insert into financial_statements(id,company_id,financial_period_id,statement_type,data_source_id,data_version_id,is_current,is_canonical,report_scope,period_basis) values (?,?,?,'BALANCE_SHEET',1,?,true,true,'SEPARATE','POINT_IN_TIME')",separate,COMPANY,PERIOD,VERSION);
    db.update("insert into financial_statement_items(id,financial_statement_id,item_code,item_name,value,unit) values (?,?,'TOTAL_ASSETS','Separate assets',12,'VND')",UUID.randomUUID(),separate);
    try {assertThat((List<?>)service.matrix("ZZTEST","HOSE","BALANCE_SHEET","FY",null,"TOTAL_ASSETS",null,null,12).data().get("series")).hasSize(2);}
    finally {db.update("delete from financial_statement_items where financial_statement_id=?",separate);db.update("delete from financial_statements where id=?",separate);}
  }
  @Test void coverageAndLineageRetainUnknownsAndNeverExposeSourceCredentials() throws Exception {
    var service=financial;
    var status=securities.status("ZZTEST","HOSE").data();assertThat(status.get("pointInTimeCertified")).isEqualTo(false);
    assertThat(status.get("availability")).isEqualTo("PARTIAL");assertThat(status.get("limitations").toString()).contains("PUBLICATION_DATES_INCOMPLETE","REPORT_SCOPE_INCOMPLETE");
    assertThat(((Map<?,?>)status.get("prices")).get("count")).isEqualTo("2");
    assertThat(service.periods("ZZTEST","HOSE").data()).hasSize(1);assertThat(market.filters().data().get("exchanges").toString()).contains("HOSE");
    db.update("update financial_statements set raw_payload_id=? where id=?",RAW,REPORT);
    db.update("update raw_payloads set source_url='https://provider.invalid/report?api_key=private-value' where id=?",RAW);
    try {String body=JSON.writeValueAsString(service.lineage("ZZTEST","HOSE",REPORT));assertThat(body).contains("ACTIVATED").doesNotContain("private-value","api_key");}
    finally {db.update("update raw_payloads set source_url=null where id=?",RAW);}
    assertThatThrownBy(()->service.lineage("ZZTEST","HOSE",OLD_REPORT)).hasMessageContaining("404");
  }
}
