package com.hethongdata.taichinh.controller.admin;

import com.hethongdata.taichinh.dto.admin.AdminConsoleDtos.*;
import com.hethongdata.taichinh.service.admin.*;
import com.hethongdata.taichinh.service.llm.NewsLlmService;
import java.util.*;
import org.springframework.http.*;
import com.hethongdata.taichinh.jwt.JwtService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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
  @PostMapping("/commands") public ResponseEntity<CommandResponse> submit(@RequestBody CommandRequest body) {
    return ResponseEntity.accepted().body(commands.submit(body));
  }
  @GetMapping(value = "/commands/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public ResponseEntity<SseEmitter> commandEvents(@org.springframework.security.core.annotation.AuthenticationPrincipal org.springframework.security.oauth2.jwt.Jwt token) {
    return ResponseEntity.ok().header("Cache-Control", "no-store").header("X-Accel-Buffering", "no")
        .body(commandEvents.subscribe(token));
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
  @PostMapping("/issues/{id}/reviews") public ReviewReceipt reviewIssue(@PathVariable UUID id,@RequestBody ReasonRequest body, @AuthenticationPrincipal Jwt jwt) {
    return reads.reviewIssue(id, body.reason(), JwtService.userId(jwt));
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
