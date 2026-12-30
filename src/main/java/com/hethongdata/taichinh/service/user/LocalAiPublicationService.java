package com.hethongdata.taichinh.service.user;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.repository.jpa.LocalAiPublicationRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.IsoFields;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LocalAiPublicationService {
    private final LocalAiPublicationRepository records;
    private final UserReadSupport read;
    private final ObjectMapper json;

    public LocalAiPublicationService(LocalAiPublicationRepository records, UserReadSupport read, ObjectMapper json) {
        this.records = records;
        this.read = read;
        this.json = json;
    }

    public UUID security(String symbol, String exchange) {
        return UUID.fromString(read.resolve(symbol, exchange).get("id").toString());
    }

    public boolean visible(UUID security, String version) {
        return records.visible(security, version);
    }

    public UserReadSupport.Page<LocalAiPublicationRepository.AdminPublication> managed(String symbol, int page, int size) {
        UserReadSupport.paging(page, size, 500);
        var rows = records.managed(symbol.strip().toUpperCase(Locale.ROOT), PageRequest.of(page, size));
        return new UserReadSupport.Page<>(rows.getContent(), rows.getTotalElements(), page, size, rows.hasNext(), UserReadSupport.meta());
    }

    public boolean restore(UUID security, String version, String actor) {
        return records.restore(security, version, actor) == 1;
    }

    public void hide(UUID security, String version, String actor) {
        records.hide(security, version, actor);
    }

    public void show(UUID security, String version, String ticker, JsonNode prediction, String actor) {
        var data = project(ticker, prediction);
        records.show(security, version, LocalDate.parse(data.path("cutoff").asText()), data.toString(), actor);
    }

    public UserReadSupport.Page<JsonNode> page(String symbol, String exchange, int page, int size) {
        UserReadSupport.paging(page, size, 500);
        var result = records.published(security(symbol, exchange), PageRequest.of(page, size));
        var items = result.getContent().stream().map(s -> {
            try { return json.readTree(s); }
            catch (JsonProcessingException e) { throw new IllegalStateException("Invalid saved forecast", e); }
        }).toList();
        return new UserReadSupport.Page<>(items, result.getTotalElements(), page, size, result.hasNext(), UserReadSupport.meta());
    }

    JsonNode project(String ticker, JsonNode source) {
        if (source == null || !"local_ai.suite.batch.output.v1".equals(source.path("schema").asText())
                || !"FROZEN_SNAPSHOT_RESEARCH".equals(source.path("execution_mode").asText())
                || !source.path("production_eligible").isBoolean() || source.path("production_eligible").asBoolean()
                || !source.path("replace_llm").isBoolean() || source.path("replace_llm").asBoolean()
                || !source.path("issued_after_origin").isBoolean() || !source.path("issued_after_origin").asBoolean()
                || !source.path("results").isArray() || source.path("results").size() != 1) throw invalid();
        var record = source.path("results").path(0);
        if (!ticker.equals(record.path("ticker").asText()) || !record.path("predictions").isObject()) throw invalid();
        var out = json.createObjectNode();
        out.put("research", true);
        LocalDate cutoff;
        try {
            if (!source.path("cutoff").asText().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid();
            cutoff = LocalDate.parse(source.path("cutoff").asText());
            Instant issued = Instant.parse(source.path("issued_at").asText());
            if (issued.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate().isBefore(cutoff)) throw invalid();
            out.put("cutoff", cutoff.toString());
            out.put("issuedAt", issued.toString());
        } catch (java.time.format.DateTimeParseException e) { throw invalid(); }
        var metrics = out.putArray("metrics");
        for (var task : List.of("direction_h1","direction_h2","direction_h3","direction_h4",
                "return_h1","drawdown_h1","volatility_h1","quantile_h1","ensemble_h1")) {
            var value = record.path("predictions").path(task);
            if (value.isMissingNode()) continue;
            String period = value.path("target_period").asText();
            int horizon = task.charAt(task.length() - 1) - '0';
            LocalDate target = cutoff.plusMonths(3L * horizon);
            String expectedPeriod = target.getYear() + "Q" + target.get(IsoFields.QUARTER_OF_YEAR);
            if (!period.equals(expectedPeriod) || !ticker.equals(value.path("ticker").asText())
                    || !value.path("horizon_quarters").isIntegralNumber() || !value.path("horizon_quarters").canConvertToInt()
                    || value.path("horizon_quarters").asInt() != horizon
                    || !("local_ai.suite." + task + ".v1.output").equals(value.path("schema").asText())
                    || !task.equals(value.path("task").asText())
                    || !value.path("production_eligible").isBoolean() || value.path("production_eligible").asBoolean()
                    || !value.path("replace_llm").isBoolean() || value.path("replace_llm").asBoolean()
                    || !out.path("cutoff").equals(value.path("cutoff"))) throw invalid();
            var metric = metrics.addObject().put("task", task).put("period", period);
            if (task.startsWith("direction") || task.equals("ensemble_h1")) {
                String direction = value.path("direction").asText();
                if (!Set.of("UP", "NOT_UP").contains(direction)) throw invalid();
                metric.put("direction", direction);
                BigDecimal score = decimal(value, "score_up");
                BigDecimal threshold = decimal(value, "threshold");
                if (score.signum() < 0 || score.compareTo(BigDecimal.ONE) > 0
                        || threshold.signum() < 0 || threshold.compareTo(BigDecimal.ONE) > 0
                        || !direction.equals(score.compareTo(threshold) >= 0 ? "UP" : "NOT_UP")) throw invalid();
                metric.put("score", score.toPlainString());
            } else if (task.equals("quantile_h1")) {
                if (!"FRACTION".equals(value.path("return_unit").asText())) throw invalid();
                BigDecimal p10 = decimal(value, "return_p10"), p50 = decimal(value, "return_p50"), p90 = decimal(value, "return_p90");
                if (p10.compareTo(p50) > 0 || p50.compareTo(p90) > 0) throw invalid();
                metric.put("p10", p10.toPlainString()).put("p50", p50.toPlainString()).put("p90", p90.toPlainString());
            } else {
                String unit = switch (task) {
                    case "return_h1" -> "ADJUSTED_PRICE_RETURN_FRACTION";
                    case "drawdown_h1" -> "MAX_CLOSE_DRAWDOWN_FRACTION";
                    default -> "ANNUALIZED_LOG_RETURN_VOLATILITY";
                };
                if (!unit.equals(value.path("units").asText())) throw invalid();
                metric.put("fraction", number(value, "prediction"));
            }
        }
        if (metrics.isEmpty()) throw invalid();
        return out;
    }

    private static String number(JsonNode source, String field) {
        return decimal(source, field).toPlainString();
    }

    private static BigDecimal decimal(JsonNode source, String field) {
        var value = source.path(field);
        if (!value.isNumber() || !Double.isFinite(value.asDouble())) throw invalid();
        return value.decimalValue();
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Invalid Local AI result for the selected symbol");
    }
}
