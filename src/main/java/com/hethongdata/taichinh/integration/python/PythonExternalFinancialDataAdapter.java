package com.hethongdata.taichinh.integration.python;

import com.hethongdata.taichinh.application.port.ExternalFinancialDataPort;
import com.hethongdata.taichinh.application.port.error.ExternalErrorCategory;
import com.hethongdata.taichinh.application.port.error.ExternalFetchException;
import com.hethongdata.taichinh.application.port.model.ExternalFetchRequest;
import com.hethongdata.taichinh.application.port.model.ExternalFetchResponse;
import com.hethongdata.taichinh.application.port.model.ExternalOperation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.Base64;
import java.security.MessageDigest;
import java.util.HexFormat;

@Component
public class PythonExternalFinancialDataAdapter implements ExternalFinancialDataPort {

    private static final Logger LOGGER = LoggerFactory.getLogger(PythonExternalFinancialDataAdapter.class);
    private static final Set<String> EQUITY_PROVIDERS = Set.of("vnstock", "vndirect", "cafef");

    private final RestClient restClient;
    private final PythonFinancialDataProperties properties;
    private final SensitiveHeaderSanitizer headerSanitizer;

    public PythonExternalFinancialDataAdapter(
            @Qualifier("pythonFinancialRestClient") RestClient restClient,
            PythonFinancialDataProperties properties,
            SensitiveHeaderSanitizer headerSanitizer) {
        this.restClient = restClient;
        this.properties = properties;
        this.headerSanitizer = headerSanitizer;
    }

    @Override
    public URI resolveUri(ExternalFetchRequest request) {
        UriComponentsBuilder builder =
                UriComponentsBuilder.fromUri(properties.getBaseUrl()).path(pathFor(request));
        if (request.operation() == ExternalOperation.FOREIGN_TRADES || request.operation() == ExternalOperation.RATIO || request.operation() == ExternalOperation.OHLCV
                || request.operation() == ExternalOperation.INDEX_OHLCV
                || request.operation() == ExternalOperation.MACRO_OBSERVATIONS) {
            addIfPresent(builder, "start", request.startDate());
            addIfPresent(builder, "end", request.endDate());
        }
        addQueryParameters(builder, request);
        return builder.build().encode().toUri();
    }

    @Override
    public ExternalFetchResponse fetch(ExternalFetchRequest request) {
        URI uri = resolveUri(request);
        long startTime = System.currentTimeMillis();
        LOGGER.debug(
                "Calling external financial data adapter: operation={}, provider={}, symbol={}, uri={}",
                request.operation(),
                request.provider(),
                request.symbol(),
                uri);
        try {
            ExternalFetchResponse response =
                    restClient
                            .get()
                            .uri(uri)
                            .accept(MediaType.APPLICATION_JSON)
                            .header("Accept-Encoding", "identity")
                            .exchange(
                                    (httpRequest, httpResponse) -> {
                                        String contentType = httpResponse.getHeaders().getContentType() == null
                                                ? "application/octet-stream" : httpResponse.getHeaders().getContentType().toString();
                                        boolean officialDisclosure = request.operation() == ExternalOperation.RAW_PROXY
                                                && com.hethongdata.taichinh.service.financial.OfficialFinancialSources.isProvider(request.provider());
                                        int maxBytes = officialDisclosure ? 25 * 1024 * 1024 : 32 * 1024 * 1024;
                                        if (httpResponse.getHeaders().getContentLength() > maxBytes)
                                            throw new ExternalFetchException(ExternalErrorCategory.PROTOCOL, httpResponse.getStatusCode().value(), "Upstream response exceeds configured safety limit");
                                        byte[] bytes = httpResponse.getBody().readNBytes(maxBytes + 1);
                                        if (bytes.length > maxBytes)
                                            throw new ExternalFetchException(ExternalErrorCategory.PROTOCOL, httpResponse.getStatusCode().value(), "Upstream response exceeds configured safety limit");
                                        String encoding = httpResponse.getHeaders().getFirst("Content-Encoding");
                                        if (request.operation() == ExternalOperation.RAW_PROXY && com.hethongdata.taichinh.service.financial.OfficialFinancialSources.isProvider(request.provider())
                                                && encoding != null && !encoding.equalsIgnoreCase("identity")) {
                                            if (encoding.equalsIgnoreCase("gzip")) {
                                                try (var gzip = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(bytes))) {
                                                    bytes = gzip.readNBytes(25 * 1024 * 1024 + 1);
                                                }
                                            } else throw new IOException("Unsupported financial disclosure content encoding");
                                        }
                                        if (request.operation() == ExternalOperation.RAW_PROXY && com.hethongdata.taichinh.service.financial.OfficialFinancialSources.isProvider(request.provider())
                                                && bytes.length > 25 * 1024 * 1024) throw new IOException("Disclosure exceeds25MiB");
                                        boolean document = request.operation() == ExternalOperation.RAW_PROXY
                                                && com.hethongdata.taichinh.service.financial.OfficialFinancialSources.isProvider(request.provider())
                                                && contentType.toLowerCase(Locale.ROOT).startsWith("application/pdf")
                                                && httpResponse.getStatusCode().is2xxSuccessful();
                                        String body = new String(bytes, StandardCharsets.UTF_8);
                                        if (document) {
                                            if (bytes.length > 25 * 1024 * 1024 || bytes.length < 5
                                                    || !new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-"))
                                                throw new IOException("Invalid financial PDF signature or size");
                                            try {
                                                String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                                                var envelope = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
                                                envelope.put("schema_version", "financial.disclosure.binary.v1");
                                                envelope.put("provider", request.provider());
                                                envelope.put("source_content_type", contentType);
                                                envelope.put("source_sha256", digest);
                                                envelope.put("source_bytes", bytes.length);
                                                envelope.put("content_base64", Base64.getEncoder().encodeToString(bytes));
                                                body = envelope.toString();
                                            } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
                                        }
                                        return new ExternalFetchResponse(
                                                    request.operation(),
                                                    request.provider(),
                                                    uri,
                                                    httpResponse.getStatusCode().value(),
                                                    document ? "application/json" : contentType,
                                                    headerSanitizer.sanitize(
                                                            httpResponse.getHeaders()),
                                                    body,
                                                    Instant.now());
                                    });
            if (response == null) {
                LOGGER.error("External financial data adapter received null response for URI: {}", uri);
                throw new ExternalFetchException(
                        ExternalErrorCategory.PROTOCOL, null, "Upstream returned no response");
            }
            long durationMs = System.currentTimeMillis() - startTime;
            LOGGER.info(
                    "External financial data adapter completed: operation={}, provider={}, symbol={}, status={}, duration={}ms",
                    request.operation(),
                    request.provider(),
                    request.symbol(),
                    response.httpStatus(),
                    durationMs);
            if (!response.isSuccessful()) {
                // IngestionService classifies HTTP failures and stores their diagnostic body.
                // Throwing here discarded the source evidence before markFailedResponse.
                LOGGER.warn("Upstream HTTP response retained for ingestion audit: status={}", response.httpStatus());
            }
            return response;
        } catch (ResourceAccessException exception) {
            long durationMs = System.currentTimeMillis() - startTime;
            ExternalErrorCategory category =
                    causedByTimeout(exception)
                            ? ExternalErrorCategory.TIMEOUT
                            : ExternalErrorCategory.TRANSPORT;
            LOGGER.error(
                    "External financial data adapter network failure: operation={}, provider={}, symbol={}, uri={}, category={}, duration={}ms, error={}",
                    request.operation(),
                    request.provider(),
                    request.symbol(),
                    uri,
                    category,
                    durationMs,
                    exception.getMessage());
            throw new ExternalFetchException(
                    category, null, safeTransportMessage(category), exception);
        } catch (RestClientException exception) {
            long durationMs = System.currentTimeMillis() - startTime;
            LOGGER.error(
                    "External financial data adapter client failure: operation={}, provider={}, symbol={}, uri={}, duration={}ms, error={}",
                    request.operation(),
                    request.provider(),
                    request.symbol(),
                    uri,
                    durationMs,
                    exception.getMessage());
            throw new ExternalFetchException(
                    ExternalErrorCategory.TRANSPORT,
                    null,
                    "Could not reach the financial data service.",
                    exception);
        } catch (ExternalFetchException exception) {
            throw exception;
        } catch (Exception exception) {
            LOGGER.error(
                    "Unexpected external financial data adapter failure: operation={}, provider={}, symbol={}, error={}",
                    request.operation(),
                    request.provider(),
                    request.symbol(),
                    exception.getMessage(),
                    exception);
            throw new ExternalFetchException(
                    ExternalErrorCategory.PROTOCOL,
                    null,
                    "The financial data service encountered an error. Please try again later.",
                    exception);
        }
    }

    private String pathFor(ExternalFetchRequest request) {
        String provider = request.provider();
        String symbol = request.symbol();
        return switch (request.operation()) {
            case HEALTH -> "/api/v1/health";
            case PROVIDERS -> "/api/v1/providers";
            case CAPABILITIES -> "/api/v1/capabilities";
            case QUOTE -> equityPath(provider, symbol, "quote");
            case OHLCV -> equityPath(provider, symbol, "ohlcv");
            case INDEX_LIST -> indexPath(provider, null, null);
            case INDEX_OHLCV -> indexPath(provider, symbol, "ohlcv");
            case INDEX_LATEST -> indexPath(provider, symbol, "latest");
            case INDEX_MEMBERS -> indexPath(provider, symbol, "members");
            case COMPANY -> companyPath(provider, symbol);
            case FINANCIAL_STATEMENT ->
                    financialStatementPath(
                            provider, symbol, requiredParameter(request, "statement"));
            case FINANCIAL_DISCLOSURES -> disclosurePath(provider, symbol);
            case RATIO -> ratioPath(provider, symbol);
            case FOREIGN_TRADES -> {
                if (!"cafef".equals(provider)) throw new IllegalArgumentException("Foreign trades require CafeF source");
                yield "/api/v1/cafef/equities/"+symbol+"/foreign-trades";
            }
            case MANAGEMENT -> cafefPath(symbol, "management");
            case SUBSIDIARIES -> cafefPath(symbol, "subsidiaries");
            case NEWS -> cafefPath(symbol, "news");
            case EVENTS -> cafefPath(symbol, "events");
            case NEWS_STATUS -> "/api/v1/vnstock-news/status";
            case NEWS_SITES -> "/api/v1/vnstock-news/sites";
            case NEWS_LATEST -> "/api/v1/vnstock-news/latest";
            case NEWS_HISTORY -> "/api/v1/vnstock-news/history";
            case NEWS_COMPANY -> "/api/v1/vnstock-news/company/" + symbol;
            case PROXY_PROVIDERS -> "/api/v1/proxy/providers";
            case RAW_PROXY -> rawProxyPath(provider, requiredParameter(request, "upstream_path"));
            case MACRO_OBSERVATIONS -> macroPath(provider);
            case FETCH_URL -> "/api/v1/url-fetch";
        };
    }

    private String equityPath(String provider, String symbol, String dataset) {
        return "/api/v1/" + equityProvider(provider) + "/equities/" + symbol + "/" + dataset;
    }

    private String disclosurePath(String provider, String symbol) {
        if (!com.hethongdata.taichinh.service.financial.OfficialFinancialSources.forSymbol(symbol).provider().equals(provider))
            throw new IllegalArgumentException("Official disclosure provider does not match issuer");
        return "/api/v1/disclosures/" + symbol;
    }

    private String indexPath(String provider, String indexCode, String dataset) {
        if (!java.util.Set.of("vnstock", "kbs", "cafef").contains(provider)) {
            throw new IllegalArgumentException(
                    "Index APIs support vnstock, kbs or cafef.");
        }
        if (("cafef".equals(provider) || "kbs".equals(provider)) && !"ohlcv".equals(dataset))
            throw new IllegalArgumentException(provider + " index adapter supports only OHLCV.");
        String path = "/api/v1/" + provider + "/indices";
        if (indexCode != null) path += "/" + indexCode;
        return dataset == null ? path : path + "/" + dataset;
    }

    private String companyPath(String provider, String symbol) {
        String normalizedProvider = equityProvider(provider);
        if (normalizedProvider.equals("vnstock")) {
            return "/api/v1/vnstock/companies/" + symbol;
        }
        return equityPath(normalizedProvider, symbol, "company");
    }

    private String financialStatementPath(String provider, String symbol, String statement) {
        String normalizedProvider = equityProvider(provider);
        return equityPath(
                normalizedProvider,
                symbol,
                "financials/" + normalizeStatement(normalizedProvider, statement));
    }

    private String ratioPath(String provider, String symbol) {
        String normalizedProvider = equityProvider(provider);
        if (normalizedProvider.equals("cafef")) {
            throw new IllegalArgumentException(
                    "CafeF does not expose a ratios route in the current API contract");
        }
        return equityPath(
                normalizedProvider,
                symbol,
                normalizedProvider.equals("vndirect") ? "ratios" : "ratio");
    }

    private String cafefPath(String symbol, String dataset) {
        return equityPath("cafef", symbol, dataset);
    }

    private String rawProxyPath(String provider, String upstreamPath) {
        if (!Set.of("vndirect", "cafef", "cafef-financial").contains(provider)
                && !com.hethongdata.taichinh.service.financial.OfficialFinancialSources.isProvider(provider)) {
            throw new IllegalArgumentException("Unsupported proxy provider: " + provider);
        }
        if (upstreamPath.isBlank() || upstreamPath.startsWith("/") || upstreamPath.contains("..")) {
            throw new IllegalArgumentException("upstream_path must be a safe relative path.");
        }
        return "/api/v1/proxy/" + provider + "/" + upstreamPath;
    }

    private String macroPath(String provider) {
        if (!Set.of("worldbank", "bis").contains(provider)) {
            throw new IllegalArgumentException("Unsupported Vietnam macro provider");
        }
        return "/api/v1/macro/" + provider + "/observations";
    }

    private void addQueryParameters(UriComponentsBuilder builder, ExternalFetchRequest request) {
        var options = request.parameters();
        switch (request.operation()) {
            case FINANCIAL_STATEMENT -> {
                addIfPresent(builder, "period", options.get("period"));
                addIfPresent(builder, "fiscal_date", options.get("fiscal_date"));
                addIfPresent(builder, "report_type", options.get("report_type"));
                addIfPresent(builder, "year", options.get("year"));
            }
            case FINANCIAL_DISCLOSURES -> {
                addIfPresent(builder, "year", options.get("year"));
                addIfPresent(builder, "page", options.get("page"));
            }
            case NEWS, EVENTS, NEWS_COMPANY -> addIfPresent(builder, "limit", options.get("limit"));
            case NEWS_LATEST, NEWS_HISTORY -> {
                addIfPresent(builder, "site", options.get("site"));
                addIfPresent(builder, "limit", options.get("limit"));
                addIfPresent(builder, "request_delay", options.get("request_delay"));
            }
            case MACRO_OBSERVATIONS -> {
                addIfPresent(builder, "country", options.get("country"));
                addIfPresent(builder, "include_monthly", options.get("include_monthly"));
            }
            case FETCH_URL -> addIfPresent(builder, "url", options.get("url"));
            // Stored proxy jobs can have provider-specific keys. Path selectors never enter the query.
            case RAW_PROXY -> options.forEach((name, value) -> {
                if (!name.equals("upstream_path") && !name.equals("statement")) builder.queryParam(name, value);
            });
            default -> { }
        }
    }

    private String equityProvider(String provider) {
        if (provider == null || !EQUITY_PROVIDERS.contains(provider)) {
            throw new IllegalArgumentException("Unsupported equity provider: " + provider);
        }
        return provider;
    }

    private String requiredParameter(ExternalFetchRequest request, String name) {
        String value = request.parameters().get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    "Missing parameter " + name + " for operation " + request.operation() + ".");
        }
        return value.trim();
    }

    private String normalizeStatement(String provider, String statement) {
        String normalized = statement.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        if (!Set.of("balance_sheet", "income_statement", "cash_flow").contains(normalized)) {
            throw new IllegalArgumentException(
                    "Unsupported financial statement type: " + statement);
        }
        return provider.equals("vnstock") ? normalized : normalized.replace('_', '-');
    }

    private void addIfPresent(UriComponentsBuilder builder, String name, Object value) {
        if (value != null) {
            builder.queryParam(name, value);
        }
    }

    private String readBody(java.io.InputStream body) throws IOException {
        return new String(body.readAllBytes(), StandardCharsets.UTF_8);
    }

    private boolean causedByTimeout(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SocketTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String safeTransportMessage(ExternalErrorCategory category) {
        return category == ExternalErrorCategory.TIMEOUT
                ? "The financial data service timed out. Please try again later."
                : "The financial data service is unavailable. Please try again later.";
    }

    private ExternalErrorCategory classifyUpstreamStatus(int status) {
        if (status == 429) {
            return ExternalErrorCategory.RATE_LIMIT;
        }
        if (status >= 500) {
            return ExternalErrorCategory.UPSTREAM_SERVER;
        }
        return ExternalErrorCategory.UPSTREAM_CLIENT;
    }

    private String friendlyUpstreamMessage(ExternalFetchRequest request, int status) {
        if (status == 404 && request.symbol() != null && !request.symbol().isBlank()) {
            return "Symbol not found: "
                    + request.symbol().toUpperCase(Locale.ROOT)
                    + " on provider "
                    + request.provider()
                    + ". Please check the security symbol.";
        }
        if (status == 429) {
            return "The data provider rate limit was reached. Please try again later.";
        }
        return "The financial data service is temporarily unavailable. Please try again later.";
    }
}
