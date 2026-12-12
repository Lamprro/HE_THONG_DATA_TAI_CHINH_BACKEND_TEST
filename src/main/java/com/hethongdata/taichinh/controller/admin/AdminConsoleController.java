package com.hethongdata.taichinh.controller.admin;

import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.*;
import com.hethongdata.taichinh.service.admin.*;
import com.hethongdata.taichinh.service.llm.NewsLlmService;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/admin/console")
public class AdminConsoleController {
  private final AdminCommandEvents commandEvents;

  private final AdminConsoleReadService reads;
  private final AdminCommandService commands;
  private final AdminRuntimeService runtime;
  private final NewsLlmService news;

  public AdminConsoleController(AdminConsoleReadService reads, AdminCommandService commands,
      AdminRuntimeService runtime, NewsLlmService news, AdminCommandEvents commandEvents) {
    this.commandEvents = commandEvents;
    this.reads = reads;
    this.commands = commands;
    this.runtime = runtime;
    this.news = news;
  }

  @GetMapping("/runtime")
  public RuntimeStatus runtime() {
    return runtime.status();
  }

  @PatchMapping("/runtime/schedulers/{name}")
  public SchedulerStatus updateScheduler(@PathVariable String name,
      @jakarta.validation.Valid @RequestBody SchedulerUpdate request, Authentication authentication) {
    return runtime.setScheduler(name, request.enabled(), authentication.getName());
  }

  @GetMapping("/datasets") public List<Map<String,Object>> datasets() { return reads.tables(); }
  @GetMapping("/runs/{runId}") public RunInspection runInspection(@PathVariable UUID runId) { return reads.inspectRun(runId); }
  @GetMapping("/data/{dataset}")
  public Map<String,Object> data(@PathVariable String dataset,
      @RequestParam(defaultValue="0") int page,
      @RequestParam(defaultValue="25") int size,
      @RequestParam(required=false) String search,
      @RequestParam(name="runId", required=false) UUID ingestionRun,
      @RequestParam(required=false) String status,
      @RequestParam(defaultValue="false") boolean rowOnly,
      @RequestParam(name="id", required=false) String id,
      @RequestParam(name="raw_payload_id", required=false) UUID rawPayloadId,
      @RequestParam(name="data_version_id", required=false) UUID dataVersionId,
      @RequestParam(name="validation_target", required=false) String validationTarget,
      @RequestParam(name="llm_run_id", required=false) UUID llmRunId,
      @RequestParam(name="is_canonical", required=false) Boolean isCanonical,
      @RequestParam(name="is_current", required=false) Boolean isCurrent,
      @RequestParam(name="is_active", required=false) Boolean isActive,
      @RequestParam(name="action", required=false) String action,
      @RequestParam(name="ingestion_job_id", required=false) UUID ingestionJobId,
      @RequestParam(name="security_id", required=false) UUID securityId,
      @RequestParam(name="data_source_id", required=false) Long dataSourceId,
      @RequestParam(name="parent_command_id", required=false) UUID parentCommandId,
      @RequestParam(name="run_id", required=false) String runId,
      @RequestParam(name="request_id", required=false) String requestId,
      @RequestParam(name="symbol", required=false) String symbol,
      @RequestParam(name="source_raw_payload_id", required=false) UUID sourceRawPayloadId,
      @RequestParam(name="report_scope", required=false) String reportScope,
      @RequestParam(name="revision_status", required=false) String revisionStatus,
      @RequestParam(name="data_domain", required=false) String dataDomain,
      @RequestParam(name="rule_code", required=false) String ruleCode,
      @RequestParam(name="severity", required=false) String severity,
      @RequestParam(name="handling_status", required=false) String handlingStatus,
      @RequestParam(name="result_status", required=false) String resultStatus,
      @RequestParam(name="interval_code", required=false) String intervalCode,
      @RequestParam(name="ingestion_run_id", required=false) UUID ingestionRunId) {
    var filters = new DatasetFilters(
        id, rawPayloadId, dataVersionId, validationTarget,
        llmRunId, isCanonical, isCurrent, isActive,
        action, ingestionJobId, securityId, dataSourceId,
        parentCommandId, runId, requestId, symbol,
        sourceRawPayloadId, reportScope, revisionStatus, dataDomain,
        ruleCode, severity, handlingStatus, resultStatus,
        intervalCode, ingestionRunId);
    return reads.browse(dataset, page, size, search, ingestionRun, status, filters, rowOnly);
  }
  @PostMapping("/commands") public ResponseEntity<CommandResponse> submit(@RequestBody CommandRequest body) {
    return ResponseEntity.accepted().body(commands.submit(body));
  }
  @GetMapping(value = "/commands/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public ResponseEntity<SseEmitter> commandEvents() {
    return ResponseEntity.ok().header("Cache-Control", "no-store").header("X-Accel-Buffering", "no")
        .body(commandEvents.subscribe());
  }

  @GetMapping("/commands/ai")
  public HistoryPage<AiCommandSummary> aiCommands(@RequestParam(defaultValue="0") int page,
      @RequestParam(defaultValue="10") int size, @RequestParam(defaultValue="") String action,
      @RequestParam(defaultValue="") String status, @RequestParam(defaultValue="") String search) {
    if (page < 0 || size < 1 || size > 500 || search.length() > 160)
      throw new IllegalArgumentException("Invalid AI history filters");
    return commands.aiHistory(page, size, action.trim(), status.trim(), search.trim());
  }
  @GetMapping("/commands/{id}") public CommandResponse command(@PathVariable UUID id) { return commands.find(id); }
  @PostMapping("/commands/{id}/acknowledge") public CommandResponse acknowledge(@PathVariable UUID id,@RequestBody ReasonRequest body) {
    return commands.acknowledge(id,body.reason());
  }
  @PostMapping("/commands/{id}/cancel") public CommandResponse cancel(@PathVariable UUID id,@RequestBody ReasonRequest body) {
    return commands.cancel(id,body.reason());
  }
  @PostMapping("/commands/{id}/retry") public ResponseEntity<CommandResponse> retry(@PathVariable UUID id,@RequestBody RetryRequest body) {
    return ResponseEntity.accepted().body(commands.retry(id,body.idempotencyKey(),body.reason(),body.reviewed()));
  }
  @GetMapping("/summary") public Summary summary() { return reads.summary(); }
  @GetMapping("/news-candidates") public List<NewsCandidate> newsCandidates(@RequestParam(defaultValue="20") int limit) {
    if(limit<1||limit>100) throw new IllegalArgumentException("limit must be 1..100");
    return reads.articleTitles(news.candidates(limit));
  }
  @GetMapping("/issues/{id}/reviews") public List<IssueReview> reviews(@PathVariable UUID id) { return reads.issueReviews(id); }
  @PostMapping("/issues/{id}/reviews") public ReviewReceipt reviewIssue(@PathVariable UUID id,@RequestBody ReasonRequest body, Authentication authentication) {
    return reads.reviewIssue(id, body.reason(), authentication.getName());
  }

  @GetMapping("/commands")
  public HistoryPage<CommandSummary> commandHistory(
          @RequestParam(defaultValue = "0") int page,
          @RequestParam(defaultValue = "10") int size,
          @RequestParam(required = false) UUID id,
          @RequestParam(defaultValue = "") String status,
          @RequestParam(defaultValue = "") String search) {
      return commands.commandHistory(page, size, id, status, search);
  }

  @GetMapping("/runs")
  public HistoryPage<RunSummary> runHistory(
          @RequestParam(defaultValue = "0") int page,
          @RequestParam(defaultValue = "10") int size,
          @RequestParam(required = false) UUID ingestionJobId,
          @RequestParam(defaultValue = "") String status,
          @RequestParam(defaultValue = "") String search) {
      return reads.runHistory(page, size, ingestionJobId, status, search);
  }
}
