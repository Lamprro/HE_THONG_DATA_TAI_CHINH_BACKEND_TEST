package com.hethongdata.taichinh.service.financial;

import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.application.port.error.ExternalErrorCategory;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.IngestionExecutionResponse;
import com.hethongdata.taichinh.entity.ingestion.IngestionJobEntity;
import com.hethongdata.taichinh.entity.ingestion.IngestionRunEntity;
import com.hethongdata.taichinh.entity.ingestion.RawPayloadEntity;
import com.hethongdata.taichinh.entity.validation.DataVersionEntity;
import com.hethongdata.taichinh.service.ingestion.IngestionExecutionException;
import com.hethongdata.taichinh.service.ingestion.IngestionRunPersistenceService;
import com.hethongdata.taichinh.repository.jpa.ingestion.RawPayloadJpaRepository;
import com.hethongdata.taichinh.repository.jpa.validation.DataVersionJpaRepository;
import com.hethongdata.taichinh.service.validation.DataVersionLifecycleService;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Builds normalized financial statements only from validated FINANCIAL_STATEMENT batches. */
@Service
public class FinancialStatementBuildService {
    public static final String FINANCIAL_STATEMENT_BUILD = "FINANCIAL_STATEMENT_BUILD";
    private static final Pattern PERIOD_KEY = Pattern.compile("^(\\d{4})[-_ ]?(Q[1-4]|FY|TTM|M(?:[1-9]|1[0-2]))$", Pattern.CASE_INSENSITIVE);

    private final DataVersionJpaRepository versions;
    private final RawPayloadJpaRepository rawPayloads;
    private final IngestionRunPersistenceService ingestionRuns;
    private final FinancialStatementBuildPersistenceService writes;
    private final DataVersionLifecycleService lifecycle;

    public FinancialStatementBuildService(
            DataVersionJpaRepository versions,
            RawPayloadJpaRepository rawPayloads,
            IngestionRunPersistenceService ingestionRuns,
            FinancialStatementBuildPersistenceService writes,
            DataVersionLifecycleService lifecycle) {
        this.versions = versions;
        this.rawPayloads = rawPayloads;
        this.ingestionRuns = ingestionRuns;
        this.writes = writes;
        this.lifecycle = lifecycle;
    }

    public boolean supports(String code) {
        return FINANCIAL_STATEMENT_BUILD.equals(code);
    }

    public IngestionExecutionResponse execute(IngestionJobEntity job, String triggerType) {
        List<DataVersionEntity> candidates =
                versions.findByDataDomainAndStatusOrderByCreatedAtAsc("FINANCIAL_STATEMENT", "ACTIVE");
        return executeCandidates(job,triggerType,candidates);
    }

    public IngestionExecutionResponse executeVersion(IngestionJobEntity job,UUID id,String trigger) {
        if(!supports(job.getCode())) throw new IllegalArgumentException("Requires FINANCIAL_STATEMENT_BUILD job");
        return executeCandidates(job,trigger,List.of(DataVersionLifecycleService.requireActive(versions,id,"FINANCIAL_STATEMENT")));
    }

    private IngestionExecutionResponse executeCandidates(IngestionJobEntity job,String triggerType,List<DataVersionEntity> candidates) {
        if (candidates.isEmpty()) {
            IngestionRunEntity run =
                    ingestionRuns.startInternalBatch(job.getDataSource(), job, triggerType, FINANCIAL_STATEMENT_BUILD);
            writes.noWork(run);
            return new IngestionExecutionResponse(run.getId(), null, "SUCCESS", 200, "application/json", null, false);
        }

        UUID latestRunId = null;
        int rejected = 0;
        boolean pendingReview = false;
        IngestionExecutionException technicalFailure = null;
        for (DataVersionEntity version : candidates) {
            IngestionRunEntity run =
                    ingestionRuns.startInternalBatch(job.getDataSource(), job, triggerType, FINANCIAL_STATEMENT_BUILD);
            latestRunId = run.getId();
            try {
                List<RawPayloadEntity> payloads =
                        rawPayloads.findByIngestionRunIdAndEntityTypeOrderByFetchedAtAsc(
                                version.getIngestionRunId(), "FINANCIAL_STATEMENT");
                if (payloads.isEmpty()) {
                    throw new IllegalStateException("FINANCIAL_STATEMENT version has no statement raw payloads: " + version.getId());
                }
                List<StatementDraft> drafts = new ArrayList<>();
                for (RawPayloadEntity payload : payloads) drafts.addAll(parse(payload));
                if (drafts.isEmpty()) {
                    throw new IllegalStateException("FINANCIAL_STATEMENT version has no parseable statement periods: " + version.getId());
                }
                drafts.forEach(draft -> draft.metadata().requireStatedUnit());
                writes.persist(version.getId(), run, drafts);
            } catch (DataVersionLifecycleService.SourceConflict conflict) {
                lifecycle.holdConflict(version.getId(), conflict);
                ingestionRuns.markFailed(run, ExternalErrorCategory.PROTOCOL.name(), null,
                        FINANCIAL_STATEMENT_BUILD + " waiting for source review: " + version.getId());
                pendingReview = true;
            } catch (RuntimeException exception) {
                IngestionExecutionException failure = ingestionRuns.markBuildFailed(run, FINANCIAL_STATEMENT_BUILD, version.getId(), exception);
                if (failure != null) technicalFailure = failure;
                lifecycle.rejectBuildFailure(version.getId(), FINANCIAL_STATEMENT_BUILD, exception);
                rejected++;
            }
        }
        if (technicalFailure != null) throw technicalFailure;
        return new IngestionExecutionResponse(
                latestRunId,
                null,
                pendingReview ? "PENDING_REVIEW" : rejected == 0 ? "SUCCESS" : "COMPLETED_WITH_REJECTIONS",
                200,
                "application/json",
                null,
                false);
    }

    List<StatementDraft> parse(RawPayloadEntity payload) {
        JsonNode root = payload.getPayload();
        if (root == null || root.isNull()) throw new IllegalArgumentException("Statement raw payload has no JSON payload: " + payload.getId());
        String symbol = firstText(root, "symbol", "code");
        if (symbol == null) symbol = payload.getSourceSymbol();
        if (symbol == null || symbol.isBlank()) throw new IllegalArgumentException("Statement raw payload has no symbol: " + payload.getId());
        String statementType = statementType(firstText(root, "dataset", "statement_type", "statementType"));
        String provider = firstText(root, "provider");
        JsonNode data = root.path("data");
        if (data.isArray()) return arrayDrafts(payload, symbol, statementType, provider, root, data);
        if (data.isObject()) return keyedDrafts(payload, symbol, statementType, provider, data);
        throw new IllegalArgumentException("Statement raw payload has unsupported data shape: " + payload.getId());
    }

    private List<StatementDraft> arrayDrafts(
            RawPayloadEntity payload, String symbol, String statementType, String provider, JsonNode root, JsonNode data) {
        Map<Period, List<ItemDraft>> grouped = new LinkedHashMap<>();
        for (JsonNode entry : data) {
            List<PeriodValue> periodValues = rowPeriodValues(entry);
            if (!periodValues.isEmpty()) {
                for (PeriodValue periodValue : periodValues) {
                    grouped.computeIfAbsent(periodValue.period(), ignored -> new ArrayList<>())
                            .add(item(entry, periodValue.value(), provider));
                }
                continue;
            }
            // A wide row with only null fiscal values is missing data, not a long row.
            boolean hasFiscalColumns = false;
            var fields = entry.fieldNames();
            while (fields.hasNext()) if (PERIOD_KEY.matcher(fields.next().trim()).matches()) hasFiscalColumns = true;
            if (hasFiscalColumns) continue;
            Period period = period(entry, root);
            grouped.computeIfAbsent(period, ignored -> new ArrayList<>()).add(item(entry, null, provider));
        }
        return grouped.entrySet().stream()
                .map(entry -> draft(payload, symbol, statementType, entry.getKey(), entry.getValue()))
                .toList();
    }

    private List<StatementDraft> keyedDrafts(
            RawPayloadEntity payload, String symbol, String statementType, String provider, JsonNode data) {
        Map<Period, List<ItemDraft>> grouped = new LinkedHashMap<>();
        data.fields().forEachRemaining(
                item -> {
                    if (!item.getValue().isObject()) return;
                    item.getValue().fields().forEachRemaining(
                            value -> {
                                Period period = period(value.getKey());
                                BigDecimal number = decimal(value.getValue());
                                if (number == null) return;
                                grouped.computeIfAbsent(period, ignored -> new ArrayList<>())
                                        .add(new ItemDraft(code(item.getKey()), item.getKey(), number, value.getValue().asText(), null, item.getKey(), item.getKey(), provider));
                            });
                });
        return grouped.entrySet().stream()
                .map(entry -> draft(payload, symbol, statementType, entry.getKey(), entry.getValue()))
                .toList();
    }

    private List<PeriodValue> rowPeriodValues(JsonNode entry) {
        List<PeriodValue> values = new ArrayList<>();
        entry.fields().forEachRemaining(field -> {
            if (!PERIOD_KEY.matcher(field.getKey().trim()).matches()) return;
            BigDecimal value = decimal(field.getValue());
            if (value != null) values.add(new PeriodValue(period(field.getKey()), field.getValue()));
        });
        return values;
    }

    private ItemDraft item(JsonNode entry, JsonNode periodValue, String provider) {
        String sourceCode = firstText(entry, "item_id", "itemCode", "item_code", "code");
        String name = firstText(entry, "item", "itemEnName", "item_name", "name", "itemVnName");
        String normalizedNameCode = code(name);
        String itemCode;
        if (sourceCode != null && !sourceCode.matches("[0-9.]+")) {
            itemCode = code(sourceCode);
        } else if (normalizedNameCode != null && !normalizedNameCode.isBlank()) {
            itemCode = normalizedNameCode;
        } else if (sourceCode != null) {
            // Some provider rows only have a Vietnamese label. ASCII normalization can erase
            // that label completely, so preserve the stable provider item ID as a fallback.
            String numericSourceCode = sourceCode.replaceFirst("\\.0+$", "");
            itemCode = "ITEM_" + code(numericSourceCode);
        } else {
            itemCode = normalizedNameCode;
        }
        if (itemCode == null || itemCode.isBlank()) throw new IllegalArgumentException("Statement item has no code/name");
        JsonNode rawValue = periodValue == null ? first(entry, "numericValue", "value", "amount") : periodValue;
        BigDecimal value = decimal(rawValue);
        if (value == null) throw new IllegalArgumentException("Statement item " + itemCode + " has no numeric value");
        Integer displayOrder = integer(first(entry, "displayOrder", "display_order"));
        return new ItemDraft(
                itemCode,
                name == null ? itemCode : name,
                value,
                rawValue.asText(),
                displayOrder,
                sourceCode == null ? itemCode : sourceCode,
                name == null ? itemCode : name,
                provider);
    }

    private Period period(JsonNode entry, JsonNode root) {
        String raw = firstText(entry, "fiscalDate", "fiscal_date", "period_end", "period", "period_key");
        if (raw != null && raw.matches("\\d{4}-\\d{2}-\\d{2}")) {
            LocalDate end = LocalDate.parse(raw);
            String reportType = firstText(entry, "reportType", "report_type");
            if (reportType == null) reportType = firstText(root, "report_type", "reportType");
            return period(end, reportType);
        }
        if (raw == null) raw = firstText(root, "period", "period_key", "fiscal_period");
        if (raw == null) throw new IllegalArgumentException("Statement item has no fiscal date/period");
        return period(raw);
    }

    private Period period(String raw) {
        Matcher matcher = PERIOD_KEY.matcher(raw.trim().toUpperCase(Locale.ROOT));
        if (!matcher.matches()) throw new IllegalArgumentException("Unsupported fiscal period " + raw);
        int year = Integer.parseInt(matcher.group(1));
        String type = matcher.group(2).toUpperCase(Locale.ROOT);
        if (type.startsWith("Q")) {
            int quarter = Integer.parseInt(type.substring(1));
            Month startMonth = Month.of((quarter - 1) * 3 + 1);
            LocalDate start = LocalDate.of(year, startMonth, 1);
            return new Period(year, type, start, start.plusMonths(3).minusDays(1));
        }
        if ("FY".equals(type)) return new Period(year, type, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
        throw new IllegalArgumentException("Fiscal period needs an explicit end date: " + raw);
    }

    private Period period(LocalDate end, String reportType) {
        String normalized = reportType == null ? "QUARTER" : reportType.toUpperCase(Locale.ROOT);
        if (normalized.contains("YEAR") || normalized.contains("ANNUAL")) {
            if (end.getDayOfMonth() != end.lengthOfMonth())
                throw new IllegalArgumentException("Annual fiscal date must be a month end");
            return new Period(end.getYear(), "FY", end.minusMonths(11).withDayOfMonth(1), end);
        }
        int quarter = (end.getMonthValue() - 1) / 3 + 1;
        LocalDate start = LocalDate.of(end.getYear(), (quarter - 1) * 3 + 1, 1);
        return new Period(end.getYear(), "Q" + quarter, start, end);
    }

    private String statementType(String dataset) {
        if (dataset == null) throw new IllegalArgumentException("Statement payload is missing dataset");
        return switch (dataset.trim().toLowerCase(Locale.ROOT).replace('-', '_')) {
            case "income_statement", "income" -> "INCOME_STATEMENT";
            case "balance_sheet", "balance" -> "BALANCE_SHEET";
            case "cash_flow", "cashflow" -> "CASH_FLOW";
            default -> throw new IllegalArgumentException("Unsupported financial statement dataset " + dataset);
        };
    }

    private static JsonNode first(JsonNode node, String... names) {
        for (String name : names) if (node.path(name).isValueNode()) return node.path(name);
        return null;
    }

    private static String firstText(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.path(name);
            if (!value.isValueNode() || value.isNull()) continue;
            String text = value.asText().trim();
            if (!text.isBlank()) return text;
        }
        return null;
    }

    private static BigDecimal decimal(JsonNode value) {
        if (value == null || value.isNull() || value.asText().isBlank()) return null;
        try { return value.isNumber() ? value.decimalValue() : new BigDecimal(value.asText().replace(",", "")); }
        catch (NumberFormatException exception) { return null; }
    }

    private static Integer integer(JsonNode value) {
        return value == null || value.isNull() ? null : value.canConvertToInt() ? value.asInt() : null;
    }

    private static String code(String value) {
        if (value == null || value.isBlank()) return null;
        return boundedItemCode(value.trim().toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", ""));
    }

    /** Keep the DB key bounded without losing identity when provider labels share a long prefix. */
    private static String boundedItemCode(String code) {
        return code.length() <= 100 ? code : code.substring(0, 87) + "_" + shortSha256(code);
    }

    /**
     * Providers can expose distinct accounting rows with the same English label.  Keep the
     * first readable normalized code, then make later collisions stable with the provider's
     * source item code so the database's per-statement item key remains unambiguous.
     */
    private static List<ItemDraft> uniqueItemCodes(List<ItemDraft> source) {
        Map<String, List<Integer>> positionsByCode = new LinkedHashMap<>();
        for (int index = 0; index < source.size(); index++) {
            positionsByCode.computeIfAbsent(source.get(index).itemCode(), ignored -> new ArrayList<>()).add(index);
        }
        List<ItemDraft> normalized = new ArrayList<>(source);
        for (List<Integer> positions : positionsByCode.values()) {
            if (positions.size() == 1) continue;
            // The suffix is derived from stable source identity, not provider row order.
            positions.sort(Comparator.comparing(index -> sourceIdentity(source.get(index))));
            Map<String, Integer> equalIdentityCount = new HashMap<>();
            for (int index : positions) {
                ItemDraft item = source.get(index);
                String identity = sourceIdentity(item);
                int duplicateNumber = equalIdentityCount.merge(identity, 1, Integer::sum);
                String candidate = item.itemCode() + "_" + shortSha256(identity);
                if (duplicateNumber > 1) candidate += "_" + duplicateNumber;
                normalized.set(
                        index,
                        new ItemDraft(boundedItemCode(candidate), item.itemName(), item.value(), item.rawValue(), item.displayOrder(), item.sourceItemCode(), item.sourceItemName(), item.provider()));
            }
        }
        return List.copyOf(normalized);
    }

    private static String sourceIdentity(ItemDraft item) {
        return (item.sourceItemCode() == null ? "" : item.sourceItemCode())
                + "\u001F"
                + (item.sourceItemName() == null ? "" : item.sourceItemName());
    }

    private static String shortSha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(12);
            for (int index = 0; index < 6; index++) result.append(String.format("%02X", digest[index]));
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public record Period(int fiscalYear, String periodType, LocalDate startDate, LocalDate endDate) {}
    private record PeriodValue(Period period, JsonNode value) {}
    public record ItemDraft(String itemCode, String itemName, BigDecimal value, String rawValue, Integer displayOrder, String sourceItemCode, String sourceItemName, String provider) {}
    private StatementDraft draft(RawPayloadEntity raw, String symbol, String type, Period period, List<ItemDraft> items) {
        validateCafeFIncomeIdentity(items);
        var metadata = FinancialStatementMetadata.parse(raw.getPayload(), period.endDate(), type);
        if ("ANNUAL".equals(metadata.periodBasis()) && !"FY".equals(period.periodType()))
            throw new IllegalArgumentException("Annual basis does not match fiscal period");
        return new StatementDraft(raw, symbol, type, metadata.reportScope(), period, uniqueItemCodes(items), metadata);
    }

    // Recheck saved raw batches too: upstream CafeF has served bank values with
    // non-bank labels. A syntactically accepted payload is not a valid statement.
    static void validateCafeFIncomeIdentity(List<ItemDraft> items) {
        ItemDraft gross = null, deductions = null, net = null;
        for (ItemDraft item : items) {
            if (!"cafef".equalsIgnoreCase(item.provider())) continue;
            if (item.sourceItemCode().startsWith("CAF_01_")) gross = item;
            if (item.sourceItemCode().startsWith("CAF_02_")) deductions = item;
            if (item.sourceItemCode().startsWith("CAF_10_")
                    && item.itemName().replaceAll("\\s", "").contains("10=01-02")) net = item;
        }
        if (gross != null && deductions != null && net != null
                && gross.value().subtract(deductions.value()).compareTo(net.value()) != 0)
            throw new IllegalArgumentException("CAFEF_INCOME_IDENTITY_MISMATCH: review source labels and values before building");
    }

    public record StatementDraft(RawPayloadEntity rawPayload, String symbol, String statementType,
            String reportScope, Period period, List<ItemDraft> items, FinancialStatementMetadata metadata) {}
}
