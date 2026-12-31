package com.hethongdata.taichinh.service.financial;

import com.hethongdata.taichinh.support.TestDatabaseConfig;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.entity.ingestion.*;
import com.hethongdata.taichinh.entity.validation.DataVersionEntity;
import com.hethongdata.taichinh.repository.jpa.financial.FinancialMetricJpaRepository;
import com.hethongdata.taichinh.repository.jpa.ingestion.*;
import com.hethongdata.taichinh.repository.jpa.validation.DataVersionJpaRepository;
import com.hethongdata.taichinh.service.ingestion.ChecksumService;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/** Real PostgreSQL constraints and rollback, synthetic fixtures only in a disposable schema. */
@EnabledIfEnvironmentVariable(named="DATA_ENRICHMENT_TEST_DB",matches="1")
class DataEnrichmentIsolatedIntegrationTests {
    static final String SCHEMA="data_enrichment_test_"+UUID.randomUUID().toString().replace("-","");
    static final UUID COMPANY=UUID.randomUUID(),SECURITY=UUID.randomUUID(),PERIOD=UUID.randomUUID();
    static JdbcTemplate admin,db;static TransactionTemplate tx;
    static org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean factory;
    static FinancialMetricJpaRepository metrics;
    static com.hethongdata.taichinh.repository.jpa.forecast.ForecastContextQueryRepository forecastPoints;
    static com.hethongdata.taichinh.repository.jpa.user.UserFinancialQueryRepository publicFinancial;
    final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    final DataVersionJpaRepository versions=mock(DataVersionJpaRepository.class);
    final RawPayloadJpaRepository raws=mock(RawPayloadJpaRepository.class);
    final IngestionRunJpaRepository runs=mock(IngestionRunJpaRepository.class);
    static DriverManagerDataSource source(String url,Properties p) {
        return new DriverManagerDataSource(url,p.getProperty("spring.datasource.username"),p.getProperty("spring.datasource.password"));
    }
    @BeforeAll static void schema() throws Exception {
        var p=TestDatabaseConfig.load();
        String url=p.getProperty("spring.datasource.url");admin=new JdbcTemplate(source(url,p));
        admin.execute("CREATE SCHEMA "+SCHEMA);
        for(String t:List.of("companies","securities","metric_definitions","financial_metrics","financial_periods","financial_statements","financial_statement_items","data_sources"))
            admin.execute("CREATE TABLE "+SCHEMA+"."+t+" (LIKE public."+t+" INCLUDING ALL)");
        admin.execute("CREATE TABLE "+SCHEMA+".raw_payloads(id uuid primary key,fetched_at timestamptz not null,ingestion_run_id uuid,source_url text)");
        admin.execute("CREATE TABLE "+SCHEMA+".data_versions(id uuid primary key,ingestion_run_id uuid,data_domain text,status text,activated_at timestamptz)");
        // Fixture IDs are explicit; no copied public sequence default is invoked.
        admin.execute("INSERT INTO "+SCHEMA+".metric_definitions SELECT * FROM public.metric_definitions");
        String scoped=url.contains("currentSchema=")?url.replaceAll("currentSchema=[^&]+","currentSchema="+SCHEMA)
                :url+(url.contains("?")?"&":"?")+"currentSchema="+SCHEMA;
        var ds=source(scoped,p);
        db=new JdbcTemplate(ds);
        factory = new org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(ds);
        factory.setPackagesToScan("com.hethongdata.taichinh.entity");
        factory.setJpaVendorAdapter(new org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        var emf = factory.getObject();
        tx = new TransactionTemplate(new org.springframework.orm.jpa.JpaTransactionManager(emf));
        var manager = org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(emf);
        metrics = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(manager)
                .getRepository(FinancialMetricJpaRepository.class);
        forecastPoints = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(manager)
                .getRepository(com.hethongdata.taichinh.repository.jpa.forecast.ForecastContextQueryRepository.class);
        publicFinancial = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(manager)
                .getRepository(com.hethongdata.taichinh.repository.jpa.user.UserFinancialQueryRepository.class);
        assertThat(db.queryForObject("SELECT current_schema()",String.class)).isEqualTo(SCHEMA);
        db.update("INSERT INTO companies(id,company_code,legal_name) VALUES (?,?,?)",COMPANY,"FIXTURE","Isolated fixture company");
        db.update("INSERT INTO securities(id,company_id,symbol,exchange,security_type,currency) VALUES (?,?,?,'HOSE','STOCK','VND')",SECURITY,COMPANY,"FPT");
        db.update("INSERT INTO financial_periods(id,fiscal_year,period_type,start_date,end_date) VALUES (?,2016,'Q2','2016-04-01','2016-06-30')",PERIOD);
        db.update("INSERT INTO data_sources(id,code,name,source_type,provider,priority,is_official,license_status,is_active) VALUES (11,'VNDIRECT','Fixture source','API','vndirect',100,false,'UNKNOWN',true)");
    }
    @AfterAll static void cleanup() {
        if (factory != null) factory.destroy();
        if(admin!=null && SCHEMA.matches("data_enrichment_test_[a-f0-9]{32}"))admin.execute("DROP SCHEMA "+SCHEMA+" CASCADE");
    }
    @BeforeEach void empty() {db.execute("TRUNCATE financial_metrics,financial_statement_items,financial_statements,raw_payloads,data_versions");}
    FinancialMetricBuildPersistenceService writer() {
        return new FinancialMetricBuildPersistenceService(metrics,versions,raws,runs,json,new ChecksumService());
    }
    DataVersionEntity batch(List<RawPayloadEntity> payloads) {
        var version=DataVersionEntity.acceptedForRun("FINANCIAL_METRIC",UUID.randomUUID(),payloads.size(),"fixture-hash");
        ReflectionTestUtils.setField(version,"id",UUID.randomUUID());
        when(versions.findByIdForUpdate(version.getId())).thenReturn(Optional.of(version));
        when(raws.findByIngestionRunIdOrderByFetchedAtDesc(version.getIngestionRunId())).thenReturn(payloads);return version;
    }
    RawPayloadEntity raw(String date,String rowSymbol,String value) throws Exception {
        var raw=mock(RawPayloadEntity.class);var source=mock(DataSourceEntity.class);UUID id=UUID.randomUUID();
        when(source.getId()).thenReturn(11L);when(raw.getDataSource()).thenReturn(source);
        when(raw.getId()).thenReturn(id);when(raw.getSourceSymbol()).thenReturn("FPT");when(raw.getSecurityId()).thenReturn(SECURITY);
        when(raw.getEntityType()).thenReturn("RATIO");when(raw.getChecksumSha256()).thenReturn("fixture-hash");
        when(raw.getFetchedAt()).thenReturn(Instant.parse(date));
        when(raw.getPayload()).thenReturn(json.readTree("""
{"provider":"vndirect","dataset":"ratios","symbol":"FPT","count":1,"data":[
{"code":"%s","ratioCode":"ROAE_TR_AVG5Q","reportDate":"2016-06-30","value":%s}]}
""".formatted(rowSymbol,value)));
        db.update("INSERT INTO raw_payloads(id,fetched_at) VALUES (?,?)",id,java.sql.Timestamp.from(Instant.parse(date)));return raw;
    }
    @Test void providerRatiosAreIdempotentAndStaleReplayCannotDisplaceNewerCanonical() throws Exception {
        var newest=raw("2026-10-08T00:00:00Z","FPT","0.24");var v=batch(List.of(newest));
        int inserted=tx.execute(s->writer().build(v.getId(),mock(IngestionRunEntity.class)));
        assertThat(inserted).isEqualTo(1);
        assertThat(v.getStatus()).isEqualTo("ACTIVATED");
        var repeat=batch(List.of(newest));int repeated=tx.execute(s->writer().build(repeat.getId(),mock(IngestionRunEntity.class)));
        assertThat(repeated).isZero();
        var stale=raw("2026-10-07T00:00:00Z","FPT","0.31");var old=batch(List.of(stale));
        tx.execute(s->writer().build(old.getId(),mock(IngestionRunEntity.class)));
        assertThat(db.queryForObject("SELECT value FROM financial_metrics WHERE is_canonical",java.math.BigDecimal.class)).isEqualByComparingTo("24");
        assertThat(db.queryForObject("SELECT count(*) FROM financial_metrics",Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT input_snapshot->>'transformation' FROM financial_metrics WHERE is_canonical",String.class)).isEqualTo("fraction_to_percent:*100");
    }
    @Test void historicalRatioPagesCrossBatchBoundaryWithoutDroppingRows() throws Exception {
        var raw=raw("2026-10-17T00:00:00Z","FPT","0.24");
        var body=json.createObjectNode().put("provider","vndirect").put("dataset","ratios").put("symbol","FPT").put("count",1201);
        var data=body.putArray("data");
        for(int i=0;i<1201;i++) data.addObject().put("code","FPT").put("ratioCode","PRICE_TO_EARNINGS")
            .put("reportDate",LocalDate.of(2017,1,1).plusDays(i).toString()).put("value",12.3456789012);
        when(raw.getPayload()).thenReturn(body);var v=batch(List.of(raw));
        int built=tx.execute(s->writer().build(v.getId(),mock(IngestionRunEntity.class)));
        assertThat(built).isEqualTo(1201);
        assertThat(db.queryForObject("SELECT count(*) FROM financial_metrics WHERE is_canonical",Integer.class)).isEqualTo(1201);
        var replay=batch(List.of(raw));
        int repeated=tx.execute(s->writer().build(replay.getId(),mock(IngestionRunEntity.class)));
        assertThat(repeated).isZero();
    }
    @Test void oneInvalidPayloadRollsBackTheWholeAcceptedBatch() throws Exception {
        var good=raw("2026-10-08T00:00:00Z","FPT","0.24");var bad=raw("2026-10-08T00:00:00Z","VCB","0.31");
        var v=batch(List.of(good,bad));
        assertThatThrownBy(()->tx.execute(s->writer().build(v.getId(),mock(IngestionRunEntity.class)))).isInstanceOf(IllegalArgumentException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM financial_metrics",Integer.class)).isZero();
        assertThat(v.getStatus()).isEqualTo("ACTIVE");
    }
    void statement(String type,Map<String,String> values) {
        UUID id=UUID.randomUUID(),raw=UUID.randomUUID(),run=UUID.randomUUID(),version=UUID.randomUUID();
        db.update("INSERT INTO raw_payloads(id,fetched_at,ingestion_run_id) VALUES (?,now(),?)",raw,run);
        db.update("INSERT INTO data_versions(id,ingestion_run_id,data_domain,status) VALUES (?,?,'FINANCIAL_STATEMENT','ACTIVATED')",version,run);
        db.update("INSERT INTO financial_statements(id,company_id,security_id,financial_period_id,statement_type,report_scope,currency,unit_scale,data_source_id,raw_payload_id,data_version_id,is_current,is_canonical) VALUES (?,?,?,?,?,'UNKNOWN','VND',1,11,?,?,true,true)",id,COMPANY,SECURITY,PERIOD,type,raw,version);
        for(var e:values.entrySet())db.update("INSERT INTO financial_statement_items(id,financial_statement_id,item_code,item_name,value,unit) VALUES (?,?,?,?,?,'VND')",UUID.randomUUID(),id,e.getKey(),e.getKey(),new java.math.BigDecimal(e.getValue()));
    }
    @Test void historicalRatiosKeepInputsAndAreIdempotentAcrossEightFormulas() {
        statement("BALANCE_SHEET",Map.of("TOTAL_ASSETS","100","LIABILITIES","60","OWNERS_EQUITY","40","CURRENT_ASSETS","20","SHORT_TERM_LIABILITIES","10","CASH_AND_CASH_EQUIVALENTS","2"));
        statement("INCOME_STATEMENT",Map.of("NET_SALES","200","NET_PROFIT_AFTER_TAX","10","GROSS_PROFIT","30","NET_PROFIT_FROM_OPERATING_ACTIVITIES","25"));
        var service=new HistoricalFinancialMetricService(metrics,new FinancialRatioCalculator(),json,new ChecksumService());
        var req=new HistoricalFinancialMetricService.Request("FPT",LocalDate.of(2016,1,1),LocalDate.of(2016,12,31));
        assertThat(tx.execute(s->service.calculate(req)).inserted()).isEqualTo(10);
        assertThat(tx.execute(s->service.calculate(req)).unchanged()).isEqualTo(10);
        assertThat(db.queryForObject("SELECT count(*) FROM financial_metrics WHERE is_canonical AND quality_status='VALID' AND input_snapshot->'inputs' IS NOT NULL",Integer.class)).isEqualTo(8);
        // Both growth rates are recorded as unavailable: the comparison quarter was never reported.
        assertThat(db.queryForObject("SELECT count(*) FROM financial_metrics WHERE is_canonical AND value IS NULL AND value_text IS NOT NULL AND quality_status='WARNING'",Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT m.value FROM financial_metrics m JOIN metric_definitions d ON d.id=m.metric_definition_id WHERE d.code='NET_MARGIN'",java.math.BigDecimal.class)).isEqualByComparingTo("5");
    }
    /** Actual public metric repository must not expose a derived value from a superseded statement. */
    @Test void restatementWithZeroDenominatorHidesStaleRatioWithoutOverwritingHistory() {
        var service=new HistoricalFinancialMetricService(metrics,new FinancialRatioCalculator(),json,new ChecksumService());
        var req=new HistoricalFinancialMetricService.Request("FPT",LocalDate.of(2016,1,1),LocalDate.of(2016,12,31));
        var date=LocalDate.of(2016,6,30);

        statement("BALANCE_SHEET",Map.of("TOTAL_ASSETS","100","LIABILITIES","60","OWNERS_EQUITY","40"));
        UUID statementA=db.queryForObject("SELECT id FROM financial_statements WHERE is_current AND is_canonical",UUID.class);
        tx.execute(s->service.calculate(req));
        var before=tx.execute(s->publicFinancial.queryMetrics(COMPANY,false,
            List.of("LIABILITIES_TO_EQUITY"),true,"Q2",date,date,org.springframework.data.domain.PageRequest.of(0,20)));
        assertThat(before.getContent()).singleElement().satisfies(row -> {
            assertThat((java.math.BigDecimal)row.get("value")).isEqualByComparingTo("1.5");
            assertThat(row.get("unit")).isEqualTo("x");
        });
        UUID metricA=(UUID)before.getContent().getFirst().get("id");
        UUID providerRaw=UUID.randomUUID(), providerRun=UUID.randomUUID(), providerVersion=UUID.randomUUID();
        db.update("INSERT INTO raw_payloads(id,fetched_at,ingestion_run_id) VALUES (?,now(),?)",providerRaw,providerRun);
        db.update("INSERT INTO data_versions(id,ingestion_run_id,data_domain,status) VALUES (?,?,'FINANCIAL_METRIC','ACTIVATED')",providerVersion,providerRun);
        tx.executeWithoutResult(s -> {
            Long definition=metrics.findMetricDefinitionIdByCode("PRICE_TO_EARNINGS");
            assertThat(metrics.insertProviderRatio(COMPANY,SECURITY,definition,date,
                new java.math.BigDecimal("12"),11L,providerRaw,providerVersion,"{}",new ChecksumService().sha256(UUID.randomUUID().toString()))).isEqualTo(1);
            metrics.reconcileBatch(COMPANY,providerRaw);
        });

        // A version can legitimately remain ACTIVATED for other statements in the same batch.
        // Only the statement revision itself is superseded, as in FinancialStatementEntity.supersede.
        db.update("UPDATE financial_statements SET is_current=false,is_canonical=false,effective_to=now() WHERE id=?",statementA);
        statement("BALANCE_SHEET",Map.of("TOTAL_ASSETS","100","LIABILITIES","80","OWNERS_EQUITY","0"));
        UUID statementB=db.queryForObject("SELECT id FROM financial_statements WHERE is_current AND is_canonical",UUID.class);
        assertThat(db.queryForObject("SELECT status FROM data_versions v JOIN financial_statements s ON s.data_version_id=v.id WHERE s.id=?",String.class,statementA)).isEqualTo("ACTIVATED");
        tx.execute(s->service.calculate(req));

        // A historical value and its input snapshot must remain intact, but no longer appear
        // as the current public ratio when B has no valid positive denominator.
        assertThat(db.queryForObject("SELECT value FROM financial_metrics WHERE id=?",java.math.BigDecimal.class,metricA)).isEqualByComparingTo("1.5");
        assertThat(db.queryForObject("SELECT input_snapshot->>'statementId' FROM financial_metrics WHERE id=?",String.class,metricA)).isEqualTo(statementA.toString());
        var afterInvalid=tx.execute(s->publicFinancial.queryMetrics(COMPANY,false,
            List.of("LIABILITIES_TO_EQUITY"),true,"Q2",date,date,org.springframework.data.domain.PageRequest.of(0,20)));
        assertThat(afterInvalid.getContent()).as("zero denominator on current revision must not display A as current").singleElement()
            .satisfies(row -> {
                assertThat(row.get("value")).isNull();
                assertThat(row.get("valueText").toString()).contains("mẫu số bằng 0");
            });
        var hiddenLineage=tx.execute(s->publicFinancial.findMetricLineage(metricA,COMPANY));
        assertThat(hiddenLineage).isNullOrEmpty();
        var comparison=tx.execute(s->publicFinancial.findSecurityMetricRows(List.of(SECURITY),List.of("LIABILITIES_TO_EQUITY"),true,date));
        assertThat(comparison).singleElement().satisfies(row -> {
            assertThat(row.get("metricState")).isEqualTo("NOT_COMPUTABLE");
            assertThat(row.get("value")).isNull();
        });
        var forecastRows=tx.execute(s->forecastPoints.findFinancialMetricSourcePoints(COMPANY,SECURITY,date,date,
            java.sql.Timestamp.from(Instant.now().plus(Duration.ofDays(1)))));
        assertThat(forecastRows)
            .noneSatisfy(row -> assertThat(row.get("id")).isEqualTo(metricA));
        var provider=tx.execute(s->publicFinancial.queryMetrics(COMPANY,false,List.of("PRICE_TO_EARNINGS"),false,null,date,date,
            org.springframework.data.domain.PageRequest.of(0,20)));
        assertThat(provider.getContent()).singleElement().satisfies(row -> {
            assertThat((java.math.BigDecimal)row.get("value")).isEqualByComparingTo("12");
            assertThat(row.get("versionId")).isEqualTo(providerVersion);
        });

        db.update("UPDATE financial_statements SET is_current=false,is_canonical=false,effective_to=now() WHERE id=?",statementB);
        statement("BALANCE_SHEET",Map.of("TOTAL_ASSETS","120","LIABILITIES","80","OWNERS_EQUITY","40"));
        UUID statementC=db.queryForObject("SELECT id FROM financial_statements WHERE is_current AND is_canonical",UUID.class);
        tx.execute(s->service.calculate(req));
        var afterValid=tx.execute(s->publicFinancial.queryMetrics(COMPANY,false,
            List.of("LIABILITIES_TO_EQUITY"),true,"Q2",date,date,org.springframework.data.domain.PageRequest.of(0,20)));
        assertThat(afterValid.getContent()).singleElement().satisfies(row -> {
            assertThat((java.math.BigDecimal)row.get("value")).isEqualByComparingTo("2.0");
            assertThat(row.get("unit")).isEqualTo("x");
            assertThat(row.get("id")).isNotEqualTo(metricA);
            var currentLineage=tx.execute(s->publicFinancial.findMetricLineage((UUID)row.get("id"),COMPANY));
            assertThat(currentLineage.get("versionId")).isEqualTo(db.queryForObject("SELECT data_version_id FROM financial_statements WHERE id=?",UUID.class,statementC));
            assertThat(db.queryForObject("SELECT input_snapshot->>'statementId' FROM financial_metrics WHERE id=?",String.class,row.get("id"))).isEqualTo(statementC.toString());
        });
        assertThat(db.queryForObject("SELECT value FROM financial_metrics WHERE id=?",java.math.BigDecimal.class,metricA)).isEqualByComparingTo("1.5");
    }
    @Test void refusesToDeriveFromUnactivatedSourceVersions() {
        statement("BALANCE_SHEET",Map.of("TOTAL_ASSETS","100","LIABILITIES","60","OWNERS_EQUITY","40"));
        db.update("UPDATE data_versions SET status='REJECTED'");
        var service=new HistoricalFinancialMetricService(metrics,new FinancialRatioCalculator(),json,new ChecksumService());
        var req=new HistoricalFinancialMetricService.Request("FPT",LocalDate.of(2016,1,1),LocalDate.of(2016,12,31));
        assertThat(tx.execute(s->service.calculate(req)).inserted()).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM financial_metrics",Integer.class)).isZero();
    }

    @Test void forecastAvailabilityNeverBackdatesUnknownPublicationOrLateIngestion() {
        tx.executeWithoutResult(status -> {
            try {
                db.update("UPDATE financial_periods SET period_type='Q1',start_date='2016-01-01',end_date='2016-03-31' WHERE id=?", PERIOD);
                statement("BALANCE_SHEET", Map.of("TOTAL_ASSETS", "100"));
                db.update("UPDATE financial_statements SET published_at=NULL,created_at='2016-08-01T00:00:00+07:00',forecast_available_at='2016-03-31T00:00:00+07:00',forecast_availability_source='PERIOD_END'");
                db.update("UPDATE financial_statement_items SET created_at='2016-08-01T00:00:00+07:00'");
                assertThat(statementPoints(LocalDate.of(2016,4,15),false)).isEmpty();
                assertThat(statementPoints(LocalDate.of(2016,8,1),false)).singleElement()
                    .satisfies(row -> assertThat(row.get("availability_source")).isEqualTo("OBSERVED_INGESTION"));
                assertThat(statementPoints(LocalDate.of(2016,8,1),true)).isEmpty();
                db.update("UPDATE financial_statements SET published_at='2016-05-01T00:00:00+07:00',created_at='2016-05-02T00:00:00+07:00'");
                db.update("UPDATE financial_statement_items SET created_at='2016-05-02T00:00:00+07:00'");
                for (boolean strict : List.of(false,true)) {
                    assertThat(statementPoints(LocalDate.of(2016,5,1),strict)).isEmpty();
                    assertThat(statementPoints(LocalDate.of(2016,5,2),strict)).singleElement()
                        .satisfies(row -> assertThat(row.get("availability_source")).isEqualTo("PUBLISHED_AT_AND_OBSERVED_INGESTION"));
                }
                db.update("UPDATE financial_statement_items SET created_at='2016-05-03T00:00:00+07:00'");
                assertThat(statementPoints(LocalDate.of(2016,5,2),false)).isEmpty();
                assertThat(statementPoints(LocalDate.of(2016,5,3),true)).hasSize(1);
            } finally { status.setRollbackOnly(); }
        });
    }

    private List<Map<String,Object>> statementPoints(LocalDate asOf, boolean strict) {
        var cutoff = java.sql.Timestamp.from(asOf.plusDays(1).atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant());
        return forecastPoints.findStatementItemSourcePoints(COMPANY,SECURITY,asOf.minusYears(1),asOf,cutoff,strict);
    }
    @Test void legacyCalculateJobUsesAuditedCanonicalWriterAndReplayKeepsHistory() {
        statement("BALANCE_SHEET",Map.of("TOTAL_ASSETS","100","LIABILITIES","60","OWNERS_EQUITY","40"));
        var actual=new HistoricalFinancialMetricService(metrics,new FinancialRatioCalculator(),json,new ChecksumService());
        var audit=mock(com.hethongdata.taichinh.service.ingestion.IngestionRunPersistenceService.class);
        var run=mock(IngestionRunEntity.class);var job=mock(IngestionJobEntity.class);
        UUID id=UUID.randomUUID();when(run.getId()).thenReturn(id);
        when(job.getParameters()).thenReturn(json.createObjectNode().put("symbol","FPT")
                .put("startDate","2016-01-01").put("endDate","2016-12-31"));
        when(audit.startInternalBatch(any(),eq(job),eq("MANUAL"),eq("FINANCIAL_METRIC_CALCULATE"))).thenReturn(run);
        var workflow=new FinancialMetricWorkflowService(null,audit,null,null,metrics,actual,runs,json,null);
        assertThat(tx.execute(s->workflow.executeCalculate(job,"MANUAL")).status()).isEqualTo("SUCCESS");
        assertThat(tx.execute(s->workflow.executeCalculate(job,"MANUAL")).runId()).isEqualTo(id);
        assertThat(db.queryForObject("SELECT count(*) FROM financial_metrics WHERE is_canonical "
                + "AND input_snapshot->'inputs' IS NOT NULL AND raw_payload_id IS NOT NULL "
                + "AND data_version_id IS NOT NULL",Integer.class)).isEqualTo(3);
        assertThat(db.queryForObject("SELECT count(*) FROM financial_metrics",Integer.class)).isEqualTo(3);
        verify(runs,times(2)).save(run);
    }
}
