package com.hethongdata.taichinh.service.market;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Parses normalized market_price.v1 responses and compatible legacy provider envelopes. */
@Component
public class MarketPricePayloadParser {
    public static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public PriceBatch parse(JsonNode payload, String entityType, String sourceSymbol,
            Instant fetchedAt) {
        if (!"QUOTE".equalsIgnoreCase(entityType) && !"OHLCV".equalsIgnoreCase(entityType)) {
            throw new IllegalArgumentException("Only QUOTE or OHLCV payloads are supported");
        }
        if (payload == null || !payload.isObject() || !payload.path("data").isArray()
                || payload.path("data").isEmpty()) {
            throw new IllegalArgumentException("Price payload requires a non-empty data array");
        }
        JsonNode data = payload.path("data");
        if (payload.has("count") && (!payload.path("count").canConvertToInt()
                || payload.path("count").asInt() != data.size())) {
            throw new IllegalArgumentException("Count does not match the number of data rows");
        }
        String envelopeSymbol = text(payload, "symbol");
        String symbol = normalizedSymbol(envelopeSymbol == null ? sourceSymbol : envelopeSymbol);
        if (sourceSymbol != null && !sourceSymbol.equalsIgnoreCase(symbol)) {
            throw new IllegalArgumentException("Payload symbol does not match source_symbol");
        }
        boolean quote = "QUOTE".equalsIgnoreCase(entityType);
        String provider = text(payload, "provider");
        boolean normalizedContract = "market_price.v1".equalsIgnoreCase(text(payload, "schema_version"));
        if (normalizedContract && !hasVndUnit(payload)) {
            throw new IllegalArgumentException("market_price.v1 payload must declare price_unit VND");
        }
        BigDecimal priceMultiplier = priceMultiplier(provider, quote, normalizedContract);
        BigDecimal valueMultiplier = !normalizedContract && "cafef".equalsIgnoreCase(provider)
                ? new BigDecimal("1000000000") : BigDecimal.ONE;
        Map<String, PriceRow> rows = new LinkedHashMap<>();
        for (JsonNode row : data) {
            if (!row.isObject()) throw new IllegalArgumentException("Price row must be an object");
            String rowSymbol = text(row, "symbol", "Symbol", "code", "ticker");
            if (rowSymbol != null && !symbol.equals(normalizedSymbol(rowSymbol))) {
                throw new IllegalArgumentException("Data row symbol differs from the requested symbol");
            }
            String interval = quote ? "snapshot" : normalizedInterval(text(row, "interval_code", "interval"));
            Instant timestamp = quote
                    ? quoteTimestamp(row, payload, fetchedAt)
                    : dailyTimestamp(row);
            BigDecimal open = scaledDecimal(row, priceMultiplier, false, "open_price", "open", "GiaMoCua");
            BigDecimal high = scaledDecimal(row, priceMultiplier, false, "high_price", "high", "GiaCaoNhat");
            BigDecimal low = scaledDecimal(row, priceMultiplier, false, "low_price", "low", "GiaThapNhat");
            BigDecimal close = scaledDecimal(row, priceMultiplier, true, "close_price", "close", "price", "GiaDongCua");
            validateOhlc(open, high, low, close, timestamp);
            BigDecimal volume = decimal(row, false, "volume", "volume_accumulated",
                    "nmVolume", "KhoiLuongKhopLenh");
            BigDecimal tradingValue = decimal(row, false, "trading_value", "total_value",
                    "nmValue", "GiaTriKhopLenh");
            BigDecimal foreignBuy = decimal(row, false, "foreign_buy_volume", "foreignBuyVolume");
            BigDecimal foreignSell = decimal(row, false, "foreign_sell_volume", "foreignSellVolume");
            nonNegative(volume, "volume");
            nonNegative(tradingValue, "trading_value");
            nonNegative(foreignBuy, "foreign_buy_volume");
            nonNegative(foreignSell, "foreign_sell_volume");
            PriceRow parsed = new PriceRow(timestamp, interval, open, high, low, close,
                    scaledDecimal(row, priceMultiplier, false, "adjusted_close", "adjusted_close_price", "adClose", "GiaDieuChinh"),
                    scaledDecimal(row, priceMultiplier, false, "reference_price", "basicPrice"),
                    scaledDecimal(row, priceMultiplier, false, "ceiling_price", "ceilingPrice"),
                    scaledDecimal(row, priceMultiplier, false, "floor_price", "floorPrice"),
                    volume, tradingValue == null ? null : tradingValue.multiply(valueMultiplier), foreignBuy, foreignSell);
            String key = timestamp + ":" + interval;
            PriceRow prior = rows.putIfAbsent(key, parsed);
            if (prior != null && !sameObservation(prior, parsed)) {
                throw new IllegalArgumentException("Conflicting data for the same timestamp and interval: " + timestamp);
            }
        }
        return new PriceBatch(symbol, List.copyOf(rows.values()));
    }

    private Instant quoteTimestamp(JsonNode row, JsonNode payload, Instant fetchedAt) {
        JsonNode value = field(row, "price_timestamp", "observed_at", "timestamp");
        if (value == null) value = field(payload, "retrieved_at");
        return value == null ? fetchedAt : timestamp(value);
    }

    private Instant dailyTimestamp(JsonNode row) {
        // Some daily providers return the trading date separately from an API retrieval-time
        // field named "time" (for example, "15:08:06"). Prefer the actual date.
        JsonNode value = field(row, "price_timestamp", "trading_date", "date", "Ngay", "time", "timestamp");
        if (value == null) throw new IllegalArgumentException("Missing trading date or timestamp");
        String raw = value.asText().trim();
        try {
            return LocalDate.parse(raw, DateTimeFormatter.ofPattern("dd/MM/uuuu"))
                    .atStartOfDay(VIETNAM_ZONE).toInstant();
        } catch (DateTimeParseException ignored) {
            // A daily candle is identified by its Vietnam trading date, not by the
            // provider's arbitrary clock time (VnStock commonly returns 07:00).
            return timestamp(value).atZone(VIETNAM_ZONE).toLocalDate()
                    .atStartOfDay(VIETNAM_ZONE).toInstant();
        }
    }

    private Instant timestamp(JsonNode value) {
        String raw = value.asText().trim();
        if (raw.matches("-?\\d{10,13}")) {
            long epoch = Long.parseLong(raw);
            return raw.replace("-", "").length() >= 13
                    ? Instant.ofEpochMilli(epoch) : Instant.ofEpochSecond(epoch);
        }
        try { return Instant.parse(raw); } catch (DateTimeParseException ignored) { }
        try { return OffsetDateTime.parse(raw).toInstant(); } catch (DateTimeParseException ignored) { }
        try { return LocalDateTime.parse(raw).atZone(VIETNAM_ZONE).toInstant(); }
        catch (DateTimeParseException ignored) { }
        try { return LocalDate.parse(raw).atStartOfDay(VIETNAM_ZONE).toInstant(); }
        catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Invalid price timestamp: " + raw, exception);
        }
    }

    private String normalizedInterval(String value) {
        if (value == null || value.equalsIgnoreCase("1D") || value.equalsIgnoreCase("daily")) return "1d";
        throw new IllegalArgumentException("OHLCV only supports the 1d interval");
    }

    private String normalizedSymbol(String value) {
        if (value == null || !value.trim().toUpperCase(Locale.ROOT).matches("[A-Z0-9._-]{1,20}")) {
            throw new IllegalArgumentException("Missing or invalid security symbol");
        }
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private void validateOhlc(BigDecimal open, BigDecimal high, BigDecimal low,
            BigDecimal close, Instant timestamp) {
        nonNegative(open, "open_price");
        nonNegative(high, "high_price");
        nonNegative(low, "low_price");
        nonNegative(close, "close_price");
        if (high != null && low != null && high.compareTo(low) < 0
                || high != null && open != null && high.compareTo(open) < 0
                || high != null && high.compareTo(close) < 0
                || low != null && open != null && low.compareTo(open) > 0
                || low != null && low.compareTo(close) > 0) {
            throw new IllegalArgumentException("Invalid OHLC values at " + timestamp);
        }
    }

    private void nonNegative(BigDecimal value, String name) {
        if (value != null && value.signum() < 0) {
            throw new IllegalArgumentException(name + " cannot be negative");
        }
    }

    private BigDecimal decimal(JsonNode row, boolean required, String... names) {
        JsonNode value = field(row, names);
        if (value == null) {
            if (required) throw new IllegalArgumentException("Missing field " + names[0]);
            return null;
        }
        if (!value.isNumber() && !value.isTextual()) {
            throw new IllegalArgumentException("Field " + names[0] + " must be numeric");
        }
        try { return new BigDecimal(value.asText().trim()); }
        catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Field " + names[0] + " must be a finite number", exception);
        }
    }

    private BigDecimal scaledDecimal(JsonNode row, BigDecimal multiplier, boolean required, String... names) {
        BigDecimal value = decimal(row, required, names);
        return value == null ? null : value.multiply(multiplier);
    }

    public static boolean hasVndUnit(JsonNode payload) {
        String nested = payload.path("normalization").path("price_unit").asText("");
        String root = payload.path("price_unit").asText("");
        return ("VND".equals(nested) && (root.isEmpty() || "VND".equals(root)))
                || (nested.isEmpty() && "VND".equals(root));
    }

    private BigDecimal priceMultiplier(String provider, boolean quote, boolean normalizedContract) {
        if (normalizedContract) return BigDecimal.ONE;
        if ("cafef".equalsIgnoreCase(provider) || "vndirect".equalsIgnoreCase(provider)
                || ("vnstock".equalsIgnoreCase(provider) && !quote)) {
            return new BigDecimal("1000");
        }
        return BigDecimal.ONE;
    }

    private boolean sameObservation(PriceRow left, PriceRow right) {
        return left.timestamp().equals(right.timestamp())
                && left.interval().equals(right.interval())
                && sameDecimal(left.open(), right.open())
                && sameDecimal(left.high(), right.high())
                && sameDecimal(left.low(), right.low())
                && sameDecimal(left.close(), right.close())
                && sameDecimal(left.adjustedClose(), right.adjustedClose())
                && sameDecimal(left.referencePrice(), right.referencePrice())
                && sameDecimal(left.ceilingPrice(), right.ceilingPrice())
                && sameDecimal(left.floorPrice(), right.floorPrice())
                && sameDecimal(left.volume(), right.volume())
                && sameDecimal(left.tradingValue(), right.tradingValue())
                && sameDecimal(left.foreignBuyVolume(), right.foreignBuyVolume())
                && sameDecimal(left.foreignSellVolume(), right.foreignSellVolume());
    }

    private boolean sameDecimal(BigDecimal left, BigDecimal right) {
        return left == null ? right == null : right != null && left.compareTo(right) == 0;
    }

    private JsonNode field(JsonNode node, String... names) {
        if (node == null) return null;
        for (String name : names) {
            JsonNode value = node.get(name);
            if (value != null && !value.isNull() && !value.asText().isBlank()) return value;
        }
        return null;
    }

    private String text(JsonNode node, String... names) {
        JsonNode value = field(node, names);
        return value == null ? null : value.asText().trim();
    }

    public record PriceBatch(String symbol, List<PriceRow> rows) {}
    public record PriceRow(Instant timestamp, String interval, BigDecimal open,
            BigDecimal high, BigDecimal low, BigDecimal close, BigDecimal adjustedClose,
            BigDecimal referencePrice, BigDecimal ceilingPrice, BigDecimal floorPrice,
            BigDecimal volume, BigDecimal tradingValue, BigDecimal foreignBuyVolume,
            BigDecimal foreignSellVolume) {}
}
