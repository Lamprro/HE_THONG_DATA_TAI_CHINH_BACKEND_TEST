package com.hethongdata.taichinh.service.macro;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.common.AppParams;
import com.hethongdata.taichinh.entity.validation.ValidationRuleEntity;
import com.hethongdata.taichinh.service.ingestion.*;
import com.hethongdata.taichinh.repository.jpa.macro.MacroSeriesJpaRepository;
import com.hethongdata.taichinh.repository.jpa.validation.ValidationRuleJpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

/** Seeds only macro sources/jobs/rule; never refreshes unrelated NEWS or equity job definitions. */
@Service
public class MacroJobCatalogService {
    private final DataSourcePersistenceService sources;
    private final IngestionJobPersistenceService jobs;
    private final ValidationRuleJpaRepository rules;
    private final MacroSeriesJpaRepository repo;
    private final ObjectMapper mapper;

    public MacroJobCatalogService(
            DataSourcePersistenceService sources,
            IngestionJobPersistenceService jobs,
            ValidationRuleJpaRepository rules,
            MacroSeriesJpaRepository repo,
            ObjectMapper mapper) {
        this.sources = sources;
        this.jobs = jobs;
        this.rules = rules;
        this.repo = repo;
        this.mapper = mapper;
    }

    @Transactional
    public Map<String, Object> seed() {
        LocalDate earliest = repo.findEarliestMarketOrStatementDate();
        if (earliest == null)
            earliest = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).minusYears(10);
        LocalDate start = LocalDate.of(earliest.getYear(), 1, 1);
        for (String provider : List.of("worldbank", "bis")) {
            String source = provider.equals("bis") ? "BIS_MACRO" : "WORLD_BANK_MACRO";
            sources.upsert(
                    source,
                    provider.equals("bis") ? "BIS Vietnam macro" : "World Bank Vietnam macro",
                    "API",
                    null,
                    provider,
                    true,
                    "FREE",
                    true);
            var parameters =
                    mapper.createObjectNode()
                            .put("operation", "MACRO_OBSERVATIONS")
                            .put("provider", provider)
                            .put("startDate", start.toString());
            var sourceParameters=parameters.putObject("parameters").put("country", "VNM");
            if(provider.equals("bis")) sourceParameters.put("include_monthly","true");
            String code =
                    provider.equals("bis")
                            ? "MACRO_VN_BIS_QUARTERLY"
                            : "MACRO_VN_WORLDBANK_QUARTERLY";
            // 08:00 Vietnam on day 15 after each completed quarter (UTC cron evaluation).
            jobs.upsert(
                    source,
                    code,
                    "Vietnam macro refresh: " + provider,
                    "MACRO",
                    "0 0 1 15 1,4,7,10 *",
                    parameters,
                    AppParams.DEFAULT_MAX_RETRIES,
                    120,
                    true);
        }
        var config =
                mapper.createObjectNode()
                        .put("schema", "macro_observations.v1")
                        .put("country", "VNM");
        rules.findByCode("MACRO_PAYLOAD_VALID")
                .ifPresentOrElse(
                        r ->
                                r.refresh(
                                        "Vietnam macro contract",
                                        "MACRO",
                                        "CRITICAL",
                                        "BUSINESS",
                                        config,
                                        "Requires official-source evidence, units, native periods,"
                                            + " count and duplicate-free observations",
                                        "MACRO_PAYLOAD_VALID"),
                        () ->
                                rules.save(
                                        ValidationRuleEntity.create(
                                                "MACRO_PAYLOAD_VALID",
                                                "Vietnam macro contract",
                                                "MACRO",
                                                "CRITICAL",
                                                "BUSINESS",
                                                config,
                                                "Requires official-source evidence, units, native"
                                                    + " periods, count and duplicate-free"
                                                    + " observations",
                                                "MACRO_PAYLOAD_VALID")));
        return Map.of(
                "jobs",
                2,
                "country",
                "VNM",
                "startDate",
                start,
                "refreshFrequency",
                "QUARTERLY",
                "sourceFrequencies",
                List.of("YEARLY", "QUARTERLY", "MONTHLY"));
    }
}
