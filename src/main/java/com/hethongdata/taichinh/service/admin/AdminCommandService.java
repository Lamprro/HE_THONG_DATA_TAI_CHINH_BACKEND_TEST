package com.hethongdata.taichinh.service.admin;

import static com.hethongdata.taichinh.security.SecurityConfiguration.currentActor;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.hethongdata.taichinh.entity.admin.AdminCommandEntity;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.AiCommandSummary;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.CommandResponse;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.CommandRequest;
import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.HistoryPage;
import com.hethongdata.taichinh.dto.ingestion.ManualIngestionRequest;
import com.hethongdata.taichinh.repository.jpa.admin.AdminCommandJpaRepository;
import com.hethongdata.taichinh.service.ingestion.*;
import com.hethongdata.taichinh.service.validation.ValidationJobService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** Dispatches existing domain services, without performing provider fetch/build logic here. */
@Service
public class AdminCommandService {
  private static final Set<String> WORKER_ACTIONS;
  static {
    var actions=new TreeSet<>(AdminAiActionService.ACTIONS);
    actions.addAll(List.of("RUN_JOB","BUILD_VERSION","BUILD_MARKET_PRICE_VERSION","MANUAL_INGESTION",
        "INGEST_VALIDATE_BUILD","PROCESS_RUN","REPLAY_RUN","VALIDATE_RAW","VALIDATE_PENDING"));
    WORKER_ACTIONS=Collections.unmodifiableSet(actions);
  }
  private final AdminCommandJpaRepository repository;
  private final ObjectMapper json;
  private final IngestionJobService jobs;
  private final IngestionService ingestion;
  private final ValidationJobService validation;
  private final Validator validator;
  private final TransactionTemplate tx;
  private final AdminPipelineService pipeline;
  private final AdminAiActionService ai;
  private final AdminCommandEvents events;
  private final UUID owner=UUID.randomUUID();
  @org.springframework.beans.factory.annotation.Value("${financial.admin.commands.enabled:true}")
  private boolean enabled=true;
  public boolean workerEnabled() {return enabled;}
  private final Set<UUID> inFlight=ConcurrentHashMap.newKeySet();
  private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(AdminCommandService.class);
  private final ScheduledExecutorService workers=Executors.newScheduledThreadPool(3, r -> {
    var t=new Thread(r,"admin-native-command"); t.setDaemon(true); return t;
  });

  public AdminCommandService(AdminCommandJpaRepository repository,
      ObjectMapper json, IngestionJobService jobs,
      IngestionService ingestion, ValidationJobService validation, Validator validator,
      PlatformTransactionManager transactions, AdminPipelineService pipeline, AdminAiActionService ai, AdminCommandEvents events) {
    this.repository=repository; this.json=json; this.jobs=jobs;
    this.ingestion=ingestion; this.pipeline=pipeline; this.ai=ai; this.events=events;
    this.validation=validation; this.validator=validator; this.tx=new TransactionTemplate(transactions);
  }
  @PostConstruct void start() {
    if(!enabled) return;
    workers.scheduleWithFixedDelay(this::work,2,1,TimeUnit.SECONDS);
    workers.scheduleWithFixedDelay(this::work,3,1,TimeUnit.SECONDS);
    workers.scheduleWithFixedDelay(this::leases,2,10,TimeUnit.SECONDS);
  }
  @PreDestroy void stop() { workers.shutdownNow(); }
  public CommandResponse submit(CommandRequest request) {
    return submit(request,null);
  }
  private CommandResponse submit(CommandRequest request,UUID parent) {
    if(!enabled) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Command worker disabled on this instance; use the configured operational instance");
    if (request.idempotencyKey()==null || request.reason()==null || request.reason().isBlank()
        || request.reason().length()>2000 || request.input()==null || !request.input().isObject())
      throw new IllegalArgumentException("idempotencyKey, reason (1..2000), and input object are required");
    rejectCredentials(request.input());
    String resource=resource(request.action(),request.input());
    String hash=hash(canonical(json.valueToTree(Map.of("action",request.action(),"reason",request.reason(),"input",request.input()))).toString());
    var previous=repository.findProjectedByIdempotencyKey(request.idempotencyKey()).orElse(null);
    if (previous != null) {
      if (!Objects.equals(parent, previous.getParentCommandId())) {
        throw new ResponseStatusException(HttpStatus.CONFLICT,"Idempotency key belongs to another retry chain");
      }
      if (!hash.equals(previous.getRequestHash()) && !legacyHashMatches(request, previous.getRequestHash())) {
        throw new ResponseStatusException(HttpStatus.CONFLICT,"Idempotency key belongs to a different request");
      }
      return find(previous.getId());
    }
    UUID id = UUID.randomUUID();
    boolean inserted = Boolean.TRUE.equals(tx.execute(status -> {
      int count = repository.insertQueued(id, request.idempotencyKey(), hash, request.action(),
          resource, request.reason(), request.input().toString(), parent, currentActor());
      if (count == 0) return false;
      return true;
    }));
    if (!inserted) {
      previous = repository.findProjectedByIdempotencyKey(request.idempotencyKey()).orElse(null);
      if (previous != null && Objects.equals(parent, previous.getParentCommandId())
          && hash.equals(previous.getRequestHash())) return find(previous.getId());
      throw new ResponseStatusException(HttpStatus.CONFLICT,"This resource already has a queued, running, or unresolved command");
    }
    events.changed(id);
    return find(id);
  }
  private String resource(String action, JsonNode in) {
    if (action==null) throw new IllegalArgumentException("action is required");
    return switch(action) {
      case "RUN_JOB" -> "job:"+uuid(in,"jobId");
      case "BUILD_VERSION" -> { uuid(in,"jobId"); yield "version:"+uuid(in,"versionId"); }
      case "BUILD_MARKET_PRICE_VERSION" -> { uuid(in,"jobId"); yield "version:"+uuid(in,"versionId"); }
      case "MANUAL_INGESTION", "INGEST_VALIDATE_BUILD" -> {
        var body=json.convertValue(in,ManualIngestionRequest.class);
        var errors=validator.validate(body);
        if (!errors.isEmpty()) throw new IllegalArgumentException(errors.iterator().next().getPropertyPath()+" is required or invalid");
        if("INGEST_VALIDATE_BUILD".equals(action)) AdminPipelineService.builder(body.getOperation());
        var normalized=new com.hethongdata.taichinh.application.port.model.ExternalFetchRequest(body.getOperation(),body.getProvider(),body.getSymbol(),body.getStartDate(),body.getEndDate(),body.getInterval(),body.safeParameters());
        yield "ingestion:"+normalized.provider()+":"+normalized.symbol()+":"+normalized.operation();
      }
      case "REPLAY_RUN" -> resource("MANUAL_INGESTION",json.valueToTree(replayInput(uuid(in,"runId"))));
      case "PROCESS_RUN" -> "run:"+uuid(in,"runId");
      case "VALIDATE_RAW" -> "raw:"+uuid(in,"rawPayloadId");
      case "VALIDATE_PENDING" -> { limit(in); yield "validation-pending"; }
      default -> { if(!AdminAiActionService.ACTIONS.contains(action)) throw new IllegalArgumentException("Unsupported native action"); yield ai.resource(action,in); }
    };
  }
  private UUID uuid(JsonNode in,String key) { return UUID.fromString(in.path(key).asText()); }
  private ManualIngestionRequest replayInput(UUID id) {
    var replay = repository.getReplayParams(id)
        .orElseThrow(() -> new IllegalArgumentException("Original ingestion run not found"));
    try {
      var input=json.readTree(replay.getRequestJson());
      if(!input.hasNonNull("operation")) throw new IllegalArgumentException("Internal builder runs must be replayed using their job; inspect current job parameters first");
      var body=new ManualIngestionRequest();
      body.setOperation(com.hethongdata.taichinh.application.port.model.ExternalOperation.valueOf(input.path("operation").asText()));
      body.setDataSourceCode(replay.getSourceCode());
      body.setProvider(input.path("provider").asText(null)); body.setSymbol(input.path("symbol").asText(null));
      if(!input.path("startDate").asText("").isBlank()) body.setStartDate(java.time.LocalDate.parse(input.path("startDate").asText()));
      if(!input.path("endDate").asText("").isBlank()) body.setEndDate(java.time.LocalDate.parse(input.path("endDate").asText()));
      body.setInterval(input.path("interval").asText(null));
      if(input.path("parameters").isObject()) body.setParameters(json.convertValue(input.path("parameters"),new com.fasterxml.jackson.core.type.TypeReference<Map<String,String>>(){}));
      return body;
    } catch(IllegalArgumentException e) { throw e; }
    catch(Exception e) { throw new IllegalArgumentException("Original request is not replayable"); }
  }
  private int limit(JsonNode in) {
    int limit=in.path("limit").asInt(50);
    if(limit<1 || limit>100) throw new IllegalArgumentException("limit must be 1..100"); return limit;
  }
  private void rejectCredentials(JsonNode node) {
    if(node.isObject()) node.fields().forEachRemaining(e -> {
      if(AdminConsoleReadService.sensitive(e.getKey())) throw new IllegalArgumentException("Credentials must not be included in operation input");
      rejectCredentials(e.getValue());
    }); else if(node.isArray()) node.forEach(this::rejectCredentials);
  }
  public CommandResponse find(UUID id) {
    return toResponse(getEntity(id));
  }

  private CommandResponse toResponse(AdminCommandEntity row) {
    return CommandResponse.builder()
            .id(row.getId())
            .idempotencyKey(row.getIdempotencyKey())
            .action(row.getAction())
            .resourceKey(row.getResourceKey())
            .reason(row.getReason())
            .principal(row.getPrincipal())
            .status(row.getStatus())
            .requestJson(safeJson(row.getRequestJson()))
            .resultJson(safeJson(row.getResultJson()))
            .progressJson(safeJson(row.getProgressJson()))
            .parentCommandId(row.getParentCommandId())
            .errorMessage(row.getErrorMessage())
            .createdAt(row.getCreatedAt())
            .startedAt(row.getStartedAt())
            .finishedAt(row.getFinishedAt())
            .acknowledgementNote(row.getAcknowledgementNote())
            .build();
  }

  private JsonNode safeJson(String text) {
    if (text == null) return null;
    try {
        return AdminConsoleReadService.safe(json.readTree(text));
    } catch (JsonProcessingException ignored) {
        return json.getNodeFactory().textNode("Invalid stored JSON");
    }
  }

  private AdminCommandEntity getEntity(UUID id) {
    return repository.findById(id)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Command not found"));
  }

  // Retry must preserve the stored JSON types and values, even when the response masks them.
  private JsonNode retryJson(String text) {
    if (text != null && !text.isBlank()) {
      try {
        JsonNode value = json.readTree(text);
        if (value.isObject()) return value;
      } catch (JsonProcessingException ignored) {
        // Do not expose the stored payload in the error response.
      }
    }
    throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid stored command data for retry");
  }

  public HistoryPage<AiCommandSummary> aiHistory(int page, int size, String action, String status, String search) {
    var records = repository.findAiHistory(AdminAiActionService.ACTIONS, action, status, search, PageRequest.of(page, size));
    return new HistoryPage<>(records.map(row ->
        new AiCommandSummary(row.getId(), row.getAction(),
            row.getResourceKey(), row.getStatus(), row.getOutcome(), row.getErrorMessage(), row.getCreatedAt())).getContent(),
        records.getTotalElements());
  }

  public CommandResponse acknowledge(UUID id,String note) {
    if(note==null || note.isBlank() || note.length()>2000) throw new IllegalArgumentException("A review note is required");
    int changed=repository.acknowledge(id, note);
    if(changed!=1) throw new ResponseStatusException(HttpStatus.CONFLICT,"Only UNKNOWN commands can be acknowledged after checking native runs");
    events.changed(id);
    return find(id);
  }
  public CommandResponse cancel(UUID id,String reason) {
    requireReason(reason);
    CommandResponse cancelled = tx.execute(s -> {
      int n=repository.cancelQueued(id, reason);
      if(n!=1) throw new ResponseStatusException(HttpStatus.CONFLICT,"Only queued commands can be cancelled; running native work cannot be interrupted safely");
      return find(id);
    });
    events.changed(id);
    return cancelled;
  }
  public CommandResponse retry(UUID id,UUID key,String reason,boolean reviewed) {
    requireReason(reason);
    if(!reviewed) throw new IllegalArgumentException("Review the original run before explicitly retrying");
    var old = getEntity(id);
    if (!Set.of("FAILED", "CANCELLED", "ACKNOWLEDGED").contains(old.getStatus()))
      throw new ResponseStatusException(HttpStatus.CONFLICT,"Retry requires a failed/cancelled or acknowledged command; UNKNOWN must be reviewed first");
    if (key != null && key.equals(old.getIdempotencyKey()))
      throw new IllegalArgumentException("Retry requires a fresh idempotency key");
    String action = old.getAction();
    if ("INGEST_VALIDATE_BUILD".equals(action) && old.getProgressJson() != null) {
      var progress = retryJson(old.getProgressJson());
      if (progress.hasNonNull("sourceRunId")) {
        var input = json.createObjectNode().put("runId", progress.path("sourceRunId").asText());
        return submit(new CommandRequest(key, "PROCESS_RUN", reason, input), id);
      }
    }
    var input = retryJson(old.getRequestJson());
    return submit(new CommandRequest(key,action,reason,input),id);
  }
  private void requireReason(String reason) { if(reason==null || reason.isBlank() || reason.length()>2000) throw new IllegalArgumentException("A reason (1..2000) is required"); }
  private void work() {
    if(!enabled) return;
    try {
      var command = tx.execute(status -> {
        var queued = repository.lockNext(WORKER_ACTIONS).orElse(null);
        if (queued != null) repository.markRunning(queued.getId(), owner);
        return queued;
      });
      if(command==null) return;
      UUID id=command.getId();
      inFlight.add(id);
      events.changed(id);
      try {
        JsonNode input=json.readTree(command.getRequestJson());
        Object result=switch(command.getAction()) {
          case "RUN_JOB" -> jobs.runOnce(uuid(input,"jobId"));
          case "BUILD_VERSION" -> jobs.runVersion(uuid(input,"jobId"),uuid(input,"versionId"));
          case "BUILD_MARKET_PRICE_VERSION" -> jobs.runPriceVersion(uuid(input,"jobId"),uuid(input,"versionId"));
          case "MANUAL_INGESTION" -> ingestion.ingest(json.treeToValue(input,ManualIngestionRequest.class));
          case "INGEST_VALIDATE_BUILD" -> pipeline.execute(json.treeToValue(input,ManualIngestionRequest.class),p->progress(id,p));
          case "PROCESS_RUN" -> pipeline.processRun(uuid(input,"runId"),p->progress(id,p));
          case "REPLAY_RUN" -> Map.of("parentRunId",uuid(input,"runId"),"execution",ingestion.ingest(replayInput(uuid(input,"runId"))));
          case "VALIDATE_RAW" -> validation.validate(uuid(input,"rawPayloadId"));
          case "VALIDATE_PENDING" -> validation.validatePending(limit(input));
          default -> ai.execute(command.getAction(),input);
        };
        repository.recordSuccess(id, owner, json.writeValueAsString(result));
        events.changed(id);
      } catch(Exception e) {
        String message=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
        var result=json.createObjectNode().put("exceptionType",e.getClass().getSimpleName());
        if(e instanceof IngestionExecutionException execution) {
          result.put("runId",execution.runId().toString());
          result.put("category",execution.category().name());
          if(execution.upstreamStatus()!=null) result.put("upstreamStatus",execution.upstreamStatus());
        }
        repository.recordFailure(id, owner,
            AdminConsoleReadService.safe(json.getNodeFactory().textNode(message.substring(0,Math.min(2000,message.length())))).asText(),
            result.toString());
        events.changed(id);
      } finally { inFlight.remove(id); }
    } catch(Exception failure) {
      // No credential/input is logged. A lost result stops its lease and becomes UNKNOWN.
      LOG.warn("Admin command claim/result unavailable: {}",failure.getClass().getSimpleName());
    }
  }
  private void progress(UUID id,JsonNode state) {
    repository.updateProgress(id, owner, AdminConsoleReadService.safe(state).toString());
    events.changed(id);
  }
  private JsonNode canonical(JsonNode node) {
    if(node.isObject()) {var out=json.createObjectNode();var keys=new TreeSet<String>();node.fieldNames().forEachRemaining(keys::add);for(String k:keys) out.set(k,canonical(node.get(k)));return out;}
    if(node.isArray()) {var out=json.createArrayNode();node.forEach(v->out.add(canonical(v)));return out;}return node;
  }
  private boolean legacyHashMatches(CommandRequest r,String existing) {
    for(var keys:List.of(List.of("action","reason","input"),List.of("action","input","reason"),List.of("reason","action","input"),List.of("reason","input","action"),List.of("input","action","reason"),List.of("input","reason","action"))) {
      var old=json.createObjectNode();for(String k:keys) old.set(k,switch(k){case "action"->json.valueToTree(r.action());case "reason"->json.valueToTree(r.reason());default->r.input();});
      if(hash(old.toString()).equals(existing)) return true;
    }return false;
  }
  private void leases() {
    if(!enabled) return;
    try {
      var active = Set.copyOf(inFlight);
      if (!active.isEmpty()) repository.renewLeases(active, owner);
      repository.expireLeases();
    } catch(Exception ignored) { /* DB outage is visible in console reads. */ }
  }
  private String hash(String text) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
    catch(Exception e) { throw new IllegalStateException(e); }
  }
}
