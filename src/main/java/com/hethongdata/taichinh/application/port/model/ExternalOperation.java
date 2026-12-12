package com.hethongdata.taichinh.application.port.model;

import java.util.Set;

public enum ExternalOperation {
    HEALTH,
    PROVIDERS,
    CAPABILITIES,
    QUOTE,
    OHLCV,
    INDEX_LIST,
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
    NEWS_STATUS,
    NEWS_SITES,
    NEWS_LATEST,
    NEWS_HISTORY,
    NEWS_COMPANY,
    PROXY_PROVIDERS,
    RAW_PROXY,
    MACRO_OBSERVATIONS,
    FETCH_URL;

    public Set<String> queryOptions() {
        return switch (this) {
            case FINANCIAL_STATEMENT -> Set.of("statement", "period", "fiscal_date", "report_type", "year");
            case FINANCIAL_DISCLOSURES -> Set.of("year", "page");
            case NEWS, EVENTS, NEWS_COMPANY -> Set.of("limit");
            case NEWS_LATEST, NEWS_HISTORY -> Set.of("site", "limit", "request_delay");
            case MACRO_OBSERVATIONS -> Set.of("country", "include_monthly");
            case FETCH_URL -> Set.of("url");
            case RAW_PROXY -> Set.of("upstream_path", "q", "size", "sort", "fields", "page", "limit",
                    "year", "period", "fiscal_date", "report_type", "site", "request_delay", "country",
                    "include_monthly", "url");
            default -> Set.of();
        };
    }
}
