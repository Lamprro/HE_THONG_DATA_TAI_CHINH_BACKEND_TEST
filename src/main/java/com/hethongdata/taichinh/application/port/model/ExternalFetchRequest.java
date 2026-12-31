package com.hethongdata.taichinh.application.port.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable provider-neutral fetch parameters. Construction normalizes identifiers and validates
 * required fields and date ranges; it does not validate financial payload quality.
 */
public record ExternalFetchRequest(
        ExternalOperation operation,
        String provider,
        String symbol,
        LocalDate startDate,
        LocalDate endDate,
        String interval,
        Map<String, String> parameters) {

    public ExternalFetchRequest {
        if (operation == null) {
            throw new IllegalArgumentException("Missing operation parameter.");
        }
        provider = normalizeProvider(provider);
        symbol = normalizeSymbol(symbol);
        interval = normalizeOptional(interval);
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);

        if (requiresSymbol(operation) && symbol == null) {
            throw new IllegalArgumentException("Missing symbol for operation " + operation + ".");
        }
        if (requiresProvider(operation) && provider == null) {
            throw new IllegalArgumentException("Missing provider for operation " + operation + ".");
        }
        if (startDate != null && endDate != null && startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("Start date cannot be after end date.");
        }
        if ((operation==ExternalOperation.RATIO || operation==ExternalOperation.FOREIGN_TRADES)
                && ((startDate==null)!=(endDate==null))) throw new IllegalArgumentException("History requires both start and end dates");
        int maximumYears = switch(operation) {
            case MACRO_OBSERVATIONS -> 20;
            case RATIO,FOREIGN_TRADES,INDEX_OHLCV -> 15;
            default -> 10;
        };
        if (startDate != null && endDate != null
                && startDate.plusYears(maximumYears).isBefore(endDate)) {
            throw new IllegalArgumentException("The date range exceeds the limit for this operation.");
        }
    }

    /** Index operations carry an index code in the symbol. */
    public boolean concernsSecurity() {
        return symbol != null && !operation.name().startsWith("INDEX_");
    }

    public static ExternalFetchRequest fromQuery(
            ExternalOperation operation, String provider, String symbol, LocalDate start, LocalDate end,
            String interval, String statement, String period, LocalDate fiscalDate, String reportType,
            Integer year, Integer page, Integer limit, String site, BigDecimal requestDelay,
            String country, Boolean includeMonthly, String url, String upstreamPath,
            String q, Integer size, String sort, String fields) {
        var options = new LinkedHashMap<String, String>();
        add(options, "statement", statement);
        add(options, "period", period);
        add(options, "fiscal_date", fiscalDate);
        add(options, "report_type", reportType);
        add(options, "year", year);
        add(options, "page", page);
        add(options, "limit", limit);
        add(options, "site", site);
        add(options, "request_delay", requestDelay);
        add(options, "country", country);
        add(options, "include_monthly", includeMonthly);
        add(options, "url", url);
        add(options, "upstream_path", upstreamPath);
        add(options, "q", q);
        add(options, "size", size);
        add(options, "sort", sort);
        add(options, "fields", fields);
        if (!operation.queryOptions().containsAll(options.keySet()))
            throw new IllegalArgumentException("Unsupported query options for " + operation);
        return new ExternalFetchRequest(operation, provider, symbol, start, end, interval, options);
    }

    private static void add(Map<String, String> options, String key, Object value) {
        if (value != null) options.put(key, value.toString());
    }

    private static boolean requiresSymbol(ExternalOperation operation) {
        return switch (operation) {
            case QUOTE,
                            OHLCV,
                            INDEX_OHLCV,
                            INDEX_LATEST,
                            INDEX_MEMBERS,
                            COMPANY,
                            FINANCIAL_STATEMENT,
                            FINANCIAL_DISCLOSURES,
                            RATIO,
                            FOREIGN_TRADES,
                            MANAGEMENT,
                            SUBSIDIARIES,
                            NEWS,
                            EVENTS,
                            NEWS_COMPANY ->
                    true;
            default -> false;
        };
    }

    private static boolean requiresProvider(ExternalOperation operation) {
        return switch (operation) {
            case HEALTH,
                            PROVIDERS,
                            CAPABILITIES,
                            NEWS_STATUS,
                            NEWS_SITES,
                            NEWS_LATEST,
                            NEWS_HISTORY,
                            NEWS_COMPANY,
                            PROXY_PROVIDERS,
                            FETCH_URL ->
                    false;
            default -> true;
        };
    }

    private static String normalizeProvider(String value) {
        String normalized = normalizeOptional(value);
        return normalized == null ? null : normalized.toLowerCase(Locale.ROOT);
    }

    private static String normalizeSymbol(String value) {
        String normalized = normalizeOptional(value);
        if (normalized == null) {
            return null;
        }
        normalized = normalized.toUpperCase(Locale.ROOT);
        if (!normalized.matches("[A-Z0-9._-]{1,20}")) {
            throw new IllegalArgumentException("The security symbol contains unsupported characters.");
        }
        return normalized;
    }

    private static String normalizeOptional(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
