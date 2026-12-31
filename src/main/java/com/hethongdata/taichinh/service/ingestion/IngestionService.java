package com.hethongdata.taichinh.service.ingestion;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.application.port.ExternalFinancialDataPort;
import com.hethongdata.taichinh.application.port.error.ExternalErrorCategory;
import com.hethongdata.taichinh.application.port.error.ExternalFetchException;
import com.hethongdata.taichinh.application.port.model.ExternalFetchRequest;
import com.hethongdata.taichinh.application.port.model.ExternalFetchResponse;
import com.hethongdata.taichinh.application.port.model.ExternalOperation;
import com.hethongdata.taichinh.common.AppParams;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.IngestionExecutionResponse;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.IngestionRunResponse;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.ManualIngestionRequest;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.RawPayloadResponse;
import com.hethongdata.taichinh.entity.ingestion.DataSourceEntity;
import com.hethongdata.taichinh.entity.ingestion.IngestionJobEntity;
import com.hethongdata.taichinh.entity.ingestion.IngestionRunEntity;
import com.hethongdata.taichinh.entity.master.SecurityEntity;
import com.hethongdata.taichinh.repository.jpa.ingestion.RawPayloadJpaRepository;
import com.hethongdata.taichinh.repository.jpa.master.SecurityJpaRepository;
import com.hethongdata.taichinh.service.user.UserReadSupport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Coordinates a fetch run: resolve the source, call the external port, parse the response, persist
 * raw data on success, and record failures against the ingestion run. Also serves the read-only
 * run/raw-payload lookups used by the ingestion diagnostics API.
 */
@Service
public class IngestionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(IngestionService.class);
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {};
    private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private java.time.Clock clock = java.time.Clock.systemUTC();

    private final SecurityJpaRepository securities;
    private final ExternalFinancialDataPort externalFinancialDataPort;
    private final DataSourcePersistenceService dataSourcePersistence;
    private final IngestionRunPersistenceService ingestionRunPersistence;
    private final RawPayloadJpaRepository rawPayloadRepository;
    private final IngestionCompletionService completionService;
    private final ChecksumService checksumService;
    private final ObjectMapper objectMapper;
    private final ObjectMapper documentObjectMapper;

    public IngestionService(
            ExternalFinancialDataPort externalFinancialDataPort,
            DataSourcePersistenceService dataSourcePersistence,
            IngestionRunPersistenceService ingestionRunPersistence,
            RawPayloadJpaRepository rawPayloadRepository,
            IngestionCompletionService completionService,
            ChecksumService checksumService,
            ObjectMapper objectMapper,
            SecurityJpaRepository securities) {
        this.securities = securities;
        this.externalFinancialDataPort = externalFinancialDataPort;
        this.dataSourcePersistence = dataSourcePersistence;
        this.ingestionRunPersistence = ingestionRunPersistence;
        this.rawPayloadRepository = rawPayloadRepository;
        this.completionService = completionService;
        this.checksumService = checksumService;
        this.objectMapper = objectMapper;
        this.documentObjectMapper = com.hethongdata.taichinh.service.financial.OfficialFinancialSources.copyForStorage(objectMapper);
    }

    @Transactional(readOnly = true)
    public Optional<IngestionRunResponse> findRun(UUID id) {
        return ingestionRunPersistence.findById(id).map(IngestionRunResponse::from);
    }

    /** Bounds list requests to prevent an accidental unbounded database read. */
    @Transactional(readOnly = true)
    public List<IngestionRunResponse> latestRuns(int limit) {
        return ingestionRunPersistence.findLatestSummaries(AppParams.pageLimit(limit));
    }

    @Transactional(readOnly = true)
    public Optional<RawPayloadResponse> findPayload(UUID id, boolean includeBody) {
        return rawPayloadRepository.findById(id).map(entity -> RawPayloadResponse.from(entity, includeBody));
    }

    @Transactional(readOnly = true)
    public List<RawPayloadResponse> findPayloadsByRun(UUID runId, boolean includeBody) {
        return rawPayloadRepository.findByIngestionRunIdOrderByFetchedAtDesc(runId).stream()
                .map(entity -> RawPayloadResponse.from(entity, includeBody))
                .toList();
    }


    public IngestionExecutionResponse ingest(ManualIngestionRequest manualRequest) {
        SecurityEntity security = requireListing(manualRequest, true);
        LOGGER.info(
                "Triggering manual ingestion: provider={}, operation={}, symbol={}",
                manualRequest.provider(),
                manualRequest.operation(),
                manualRequest.symbol());
        ExternalFetchRequest request = manualRequest.toFetchRequest();
        DataSourceEntity source;
        if (manualRequest.dataSourceCode() != null && !manualRequest.dataSourceCode().isBlank()) {
            source = dataSourcePersistence.findEntityActiveByCode(manualRequest.dataSourceCode().trim())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "No active data source configured with code " + manualRequest.dataSourceCode()));
        } else {
            source = dataSourcePersistence.findEntityActiveByProvider(request.provider())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "No active data source configured for provider " + request.provider()));
        }
        if (!"API".equalsIgnoreCase(source.getSourceType())) {
            throw new IllegalArgumentException("Manual HTTP ingestion requires an API data source; selected "
                    + source.getCode() + " has type " + source.getSourceType());
        }
        return execute(request, source, null, "MANUAL", security == null ? null : security.getId(),
                security == null ? manualRequest.exchange() : security.getExchange());
    }

    /**
     * The listing a manual request is about, or null when it is not about one security. Refuses an unknown or
     * ambiguous symbol before anything is queued or fetched.
     *
     * @param allowNewSymbol lets a COMPANY profile be read before its symbol exists in the master data
     */
    public SecurityEntity requireListing(ManualIngestionRequest manualRequest, boolean allowNewSymbol) {
        ExternalFetchRequest request = manualRequest.toFetchRequest();
        String exchange = UserReadSupport.option(manualRequest.exchange(), AppParams.SECURITY_EXCHANGES);
        if (!request.concernsSecurity()) {
            if (exchange != null) throw new IllegalArgumentException("exchange applies only to a security symbol");
            return null;
        }
        if (allowNewSymbol && request.operation() == ExternalOperation.COMPANY
                && securities.findAllBySymbolIgnoreCase(request.symbol()).isEmpty()) return null;
        return listing(request.symbol(), exchange);
    }

    private SecurityEntity listing(String symbol, String exchange) {
        return securities.findListing(symbol, exchange).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Security symbol not found: " + symbol + (exchange == null ? "" : " on " + exchange)));
    }

    public IngestionExecutionResponse ingestJob(IngestionJobEntity job, String triggerType) {
        LOGGER.info("Triggering job ingestion: jobCode={}, triggerType={}", job.getCode(), triggerType);
        ExternalFetchRequest request = requestFromJob(job);
        String exchange = optionalText(job.getParameters(), "exchange");
        UUID securityId = securityIdFromJob(job);
        if (securityId == null && request.concernsSecurity()) securityId = listing(request.symbol(), exchange).getId();
        return execute(request, job.getDataSource(), job, triggerType, securityId, exchange);
    }

    private IngestionExecutionResponse execute(
            ExternalFetchRequest request,
            DataSourceEntity source,
            IngestionJobEntity job,
            String triggerType,
            UUID securityId,
            String exchange) {
        URI requestUri = externalFinancialDataPort.resolveUri(request);
        IngestionRunEntity run =
                ingestionRunPersistence.start(source, job, triggerType, request, exchange, requestUri);
        UUID runId = run.getId();

        LOGGER.info(
                "Starting ingestion execution: runId={}, provider={}, operation={}, symbol={}, triggerType={}, uri={}",
                runId,
                request.provider(),
                request.operation(),
                request.symbol(),
                triggerType,
                requestUri);

        try {
            ExternalFetchResponse response = externalFinancialDataPort.fetch(request);
            if (!response.isSuccessful()) {
                ParsedBody errorBody = parseDiagnosticBody(response);
                int upstreamStatus = sourceStatus(errorBody.json(), response.httpStatus());
                ExternalErrorCategory category = rateLimited(errorBody.json())
                        ? ExternalErrorCategory.RATE_LIMIT : ExternalErrorCategory.fromHttpStatus(upstreamStatus);
                String message = "Upstream returned HTTP " + upstreamStatus;
                LOGGER.warn(
                        "Ingestion run {} upstream rejected: status={}, category={}, message={}",
                        runId,
                        response.httpStatus(),
                        category,
                        message);
                ingestionRunPersistence.markFailedResponse(
                        run,
                        category.name(),
                        response,
                        errorBody.json(),
                        errorBody.text(),
                        message,
                        upstreamStatus);
                throw new IngestionExecutionException(
                        runId, category, upstreamStatus, message, null);
            }

            ParsedBody parsedBody = parseBody(response);
            String checksum = checksumService.sha256(response.rawBody());
            boolean duplicate =
                    rawPayloadRepository
                            .findTopByDataSourceIdAndChecksumSha256OrderByFetchedAtDesc(source.getId(), checksum)
                            .isPresent();
            UUID rawId =
                    completionService.persistSuccess(
                            run,
                            source,
                            request,
                            response,
                            parsedBody.json(),
                            parsedBody.text(),
                            checksum,
                            duplicate,
                            securityId);

            LOGGER.info(
                    "Ingestion run {} succeeded: rawId={}, status={}, duplicate={}, checksum={}",
                    runId,
                    rawId,
                    response.httpStatus(),
                    duplicate,
                    checksum);

            return new IngestionExecutionResponse(
                    runId,
                    rawId,
                    "SUCCESS",
                    response.httpStatus(),
                    response.contentType(),
                    checksum,
                    duplicate);
        } catch (IngestionExecutionException exception) {
            throw exception;
        } catch (ExternalFetchException exception) {
            LOGGER.warn(
                    "Ingestion run {} external fetch failure: category={}, upstreamStatus={}, message={}",
                    runId,
                    exception.category(),
                    exception.upstreamStatus(),
                    exception.getMessage());
            ingestionRunPersistence.markFailed(
                    run,
                    exception.category().name(),
                    exception.upstreamStatus(),
                    exception.getMessage());
            throw new IngestionExecutionException(
                    runId,
                    exception.category(),
                    exception.upstreamStatus(),
                    exception.getMessage(),
                    exception);
        } catch (RuntimeException exception) {
            LOGGER.error("Ingestion run {} failed during internal processing", runId, exception);
            String safeMessage = "Internal ingestion processing failed";
            ingestionRunPersistence.markFailed(
                    run, ExternalErrorCategory.PROTOCOL.name(), null, safeMessage);
            throw new IngestionExecutionException(
                    runId, ExternalErrorCategory.PROTOCOL, null, safeMessage, exception);
        }
    }

    private ExternalFetchRequest requestFromJob(IngestionJobEntity job) {
        JsonNode config = job.getParameters();
        String operationValue = requiredText(config, "operation");
        ExternalOperation operation;
        try {
            operation = ExternalOperation.valueOf(operationValue.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "Unsupported job operation: " + operationValue, exception);
        }
        String provider = optionalText(config, "provider");
        if (provider == null && job.getDataSource().getProvider() != null) {
            provider = job.getDataSource().getProvider();
        }
        JsonNode nestedParameters = config.path("parameters");
        Map<String, String> parameters =
                nestedParameters.isObject()
                        ? objectMapper.convertValue(nestedParameters, STRING_MAP)
                        : Map.of();
        LocalDate startDate = parseDate(optionalText(config, "startDate"));
        LocalDate endDate = parseDate(optionalText(config, "endDate"));
        if (operation == ExternalOperation.MACRO_OBSERVATIONS && endDate == null) {
            endDate = LocalDate.now(clock.withZone(VIETNAM_ZONE));
        }
        Integer lookbackDays = optionalPositiveInt(config, "lookbackDays");
        if (lookbackDays != null) {
            // A scheduled price job needs a moving window, not fixed calendar dates from its seed
            // definition.
            endDate = LocalDate.now(clock.withZone(VIETNAM_ZONE));
            startDate = endDate.minusDays(lookbackDays);
        }
        return new ExternalFetchRequest(
                operation,
                provider,
                firstText(config, "symbol", "indexCode"),
                startDate,
                endDate,
                optionalText(config, "interval"),
                parameters);
    }

    private String requiredText(JsonNode node, String field) {
        String value = optionalText(node, field);
        if (value == null) {
            throw new IllegalArgumentException("Job parameter " + field + " is required");
        }
        return value;
    }

    private String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() || value.asText().isBlank()
                ? null
                : value.asText().trim();
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = optionalText(node, field);
            if (value != null) return value;
        }
        return null;
    }

    private LocalDate parseDate(String value) {
        return value == null ? null : LocalDate.parse(value);
    }

    /** Provisioned security jobs carry their immutable security id. */
    private UUID securityIdFromJob(IngestionJobEntity job) {
        String securityId = optionalText(job.getParameters(), "securityId");
        return securityId == null ? null : UUID.fromString(securityId);
    }

    private Integer optionalPositiveInt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        int result = value.asInt(-1);
        if (result < 1 || result > 3650) {
            throw new IllegalArgumentException(field + " must be between 1 and 3650");
        }
        return result;
    }

    private ParsedBody parseBody(ExternalFetchResponse response) {
        String contentType = response.contentType().toLowerCase(Locale.ROOT);
        if (!contentType.contains("json")) {
            return new ParsedBody(null, response.rawBody());
        }
        try {
            boolean officialDocument = response.operation() == ExternalOperation.RAW_PROXY
                    && com.hethongdata.taichinh.service.financial.OfficialFinancialSources.isProvider(response.provider());
            return new ParsedBody((officialDocument ? documentObjectMapper : objectMapper).readTree(response.rawBody()), null);
        } catch (JsonProcessingException exception) {
            throw new ExternalFetchException(
                    ExternalErrorCategory.PROTOCOL,
                    response.httpStatus(),
                    "Upstream declared JSON but returned malformed content",
                    exception);
        }
    }

    private ParsedBody parseDiagnosticBody(ExternalFetchResponse response) {
        if (!response.contentType().toLowerCase(Locale.ROOT).contains("json")) {
            return new ParsedBody(null, response.rawBody());
        }
        try {
            return new ParsedBody(objectMapper.readTree(response.rawBody()), null);
        } catch (JsonProcessingException exception) {
            return new ParsedBody(null, response.rawBody());
        }
    }

    /** The gateway answers 502 for any source failure and names the source's own status as HTTP_nnn. */
    private static int sourceStatus(JsonNode body, int gatewayStatus) {
        String reason = body == null ? "" : body.path("detail").path("provider_error").asText();
        return reason.matches("HTTP_[45]\\d\\d") ? Integer.parseInt(reason.substring(5)) : gatewayStatus;
    }

    /** SDK-backed sources report an exception name or code instead of a status. */
    private static boolean rateLimited(JsonNode body) {
        return body != null && body.path("detail").path("provider_error").asText()
                .toUpperCase(Locale.ROOT).replace("_", "").contains("RATELIMIT");
    }

    private record ParsedBody(JsonNode json, String text) {}
}
