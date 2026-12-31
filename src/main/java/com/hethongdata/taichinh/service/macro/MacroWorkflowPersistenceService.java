package com.hethongdata.taichinh.service.macro;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.entity.ingestion.IngestionRunEntity;
import com.hethongdata.taichinh.entity.macro.MacroObservationEntity;
import com.hethongdata.taichinh.entity.macro.MacroSeriesEntity;
import com.hethongdata.taichinh.repository.jpa.macro.MacroObservationJpaRepository;
import com.hethongdata.taichinh.repository.jpa.macro.MacroSeriesJpaRepository;
import com.hethongdata.taichinh.repository.jpa.validation.ValidationResultJpaRepository;
import com.hethongdata.taichinh.repository.jpa.ingestion.*;
import com.hethongdata.taichinh.repository.jpa.validation.DataVersionJpaRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/** One atomic commit per validated raw batch; immutable raw/version audit survives corrections. */
@Service
public class MacroWorkflowPersistenceService {
    private final DataVersionJpaRepository versions;
    private final RawPayloadJpaRepository rawPayloads;
    private final IngestionRunJpaRepository runs;
    private final MacroSeriesJpaRepository macroSeries;
    private final MacroObservationJpaRepository observations;
    private final DataSourceJpaRepository sources;
    private final ValidationResultJpaRepository validations;
    private final MacroPayloadParser parser;
    private final ObjectMapper mapper;

    public MacroWorkflowPersistenceService(
            DataVersionJpaRepository versions,
            RawPayloadJpaRepository rawPayloads,
            IngestionRunJpaRepository runs,
            MacroSeriesJpaRepository macroSeries,
            MacroObservationJpaRepository observations,
            DataSourceJpaRepository sources,
            ValidationResultJpaRepository validations,
            MacroPayloadParser parser,
            ObjectMapper mapper) {
        this.versions = versions;
        this.rawPayloads = rawPayloads;
        this.runs = runs;
        this.macroSeries = macroSeries;
        this.observations = observations;
        this.sources = sources;
        this.validations = validations;
        this.parser = parser;
        this.mapper = mapper;
    }

    @Transactional
    public Map<String, Integer> build(UUID versionId, IngestionRunEntity run) {
        var version = versions.findByIdForUpdate(versionId).orElseThrow();
        if (!"MACRO".equals(version.getDataDomain()) || !"ACTIVE".equals(version.getStatus()))
            throw new IllegalStateException("Macro version is not ACTIVE");
        var payloads =
                rawPayloads.findByIngestionRunIdAndEntityTypeOrderByFetchedAtAsc(
                        version.getIngestionRunId(), "MACRO_OBSERVATIONS");
        if (payloads.size() != 1
                || rawPayloads.countByIngestionRunId(version.getIngestionRunId()) != 1)
            throw new IllegalArgumentException("Expected one validated macro batch");
        var raw = payloads.getFirst();
        if (!validations.existsByRawPayloadIdAndRuleCodeAndStatus(raw.getId(), "MACRO_PAYLOAD_VALID", "PASS"))
            throw new IllegalStateException(
                    "Macro contract validation audit is required before materialization");
        var batch = parser.parse(raw.getPayload(), raw.getDataSource().getProvider());
        Long sourceId = raw.getDataSource().getId();
        // Serializes first inserts and corrections for one source across different raw versions.
        sources.findByIdForUpdate(sourceId).orElseThrow();
        int inserted = 0, updated = 0, unchanged = 0, stale = 0;
        for (var series : batch.series()) {
            var definition = macroSeries.findByDataSourceIdAndCode(sourceId, series.code())
                    .orElseGet(() -> macroSeries.save(MacroSeriesEntity.create(sourceId, series.code(),
                            series.name(), "VNM", series.frequency(), series.unit(), series.description())));
            if (!"VNM".equals(definition.getCountryCode())
                    || !series.frequency().equals(definition.getFrequency())
                    || !series.unit().equals(definition.getUnit()))
                throw new IllegalStateException(
                        "Existing macro definition has incompatible country/frequency/unit");
            UUID seriesId = definition.getId();
            for (var observation : series.observations()) {
                var current = observations.findByMacroSeriesIdAndObservationDate(seriesId, observation.date())
                        .orElse(null);
                if (current == null) {
                    observations.save(MacroObservationEntity.create(seriesId, observation.date(),
                            observation.value(), raw.getId(), versionId));
                    inserted++;
                    continue;
                }
                var previousRawId = current.getRawPayloadId();
                Instant previousFetchedAt = previousRawId == null ? null
                        : rawPayloads.findById(previousRawId).map(payload -> payload.getFetchedAt()).orElse(null);
                if (previousFetchedAt != null && previousFetchedAt.isAfter(raw.getFetchedAt())) {
                    stale++;
                } else if (current.getValue() != null && current.getValue().compareTo(observation.value()) == 0) {
                    unchanged++;
                } else {
                    current.replace(observation.value(), raw.getId(), versionId);
                    updated++;
                }
            }
            // A period the source lists without a value stays visible as a gap; a stored value is never cleared.
            for (var date : series.missing()) {
                if (observations.findByMacroSeriesIdAndObservationDate(seriesId, date).isPresent()) continue;
                observations.save(MacroObservationEntity.create(seriesId, date, null, raw.getId(), versionId));
                inserted++;
            }
        }
        var counts =
                Map.of(
                        "observations",
                        batch.count(),
                        "inserted",
                        inserted,
                        "updated",
                        updated,
                        "unchanged",
                        unchanged,
                        "stale",
                        stale);
        run.markWorkflowSuccess(
                mapper.valueToTree(
                        Map.of(
                                "workflow",
                                "MACRO_BUILD",
                                "sourceVersionId",
                                versionId,
                                "counts",
                                counts)),
                Instant.now(),
                batch.count(),
                inserted,
                updated);
        runs.save(run);
        if (inserted + updated == 0)
            version.markRejected(
                    "Macro batch contributed no new/corrected observations; duplicate or stale"
                        + " replay");
        else version.markActivated();
        versions.save(version);
        return counts;
    }
}
