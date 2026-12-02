package com.hethongdata.taichinh.controller.admin;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import com.hethongdata.taichinh.service.user.UserReadSupport.Page;
import com.hethongdata.taichinh.repository.jpa.LocalAiPublicationRepository.AdminPublication;
import java.security.Principal;
import com.hethongdata.taichinh.service.user.LocalAiPublicationService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/local-ai")
public class LocalAiAdminController {
    private final RestClient client;
    private final String token;
    private final LocalAiPublicationService publications;

    public LocalAiAdminController(RestClient.Builder builder,
            @Value("${LOCAL_AI_SERVICE_URL:http://local-ai-service:8765}") String url,
            @Value("${LOCAL_AI_SERVICE_TOKEN:}") String token, LocalAiPublicationService publications) {
        this.publications = publications;
        this.token = token;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(15000);
        this.client = builder.clone().baseUrl(url).requestFactory(factory).build();
    }

    public record Operation(@NotBlank @Size(min = 5, max = 300) String reason) {}
    public record Schedule(@jakarta.validation.constraints.NotNull Boolean enabled,
            @jakarta.validation.constraints.Pattern(regexp = "canonical|monthly") String mode) {}

    @GetMapping("/market-suite")
    public JsonNode marketPackages(@RequestParam(defaultValue = "") String version) {
        if (!version.matches("[a-z0-9-]{0,64}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Phiên bản không hợp lệ");
        return call(HttpMethod.GET, "/api/market-suite" + (version.isEmpty() ? "" : "?include_version=" + version), null);
    }

    @GetMapping("/market-suite/training-history")
    public JsonNode trainingHistory(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size) {
        validatePage(page, size);
        return call(HttpMethod.GET, "/api/market-suite/training-history?page=" + page + "&size=" + size, null);
    }

    private void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 500)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Trang không hợp lệ");
    }

    @PostMapping("/market-suite/train")
    public JsonNode trainMarketSuite(@Valid @RequestBody Operation operation, Principal principal) {
        return call(HttpMethod.POST, "/api/market-suite/train",
                Map.of("reason", operation.reason().strip(), "actor", principal.getName()));
    }

    @GetMapping("/market-suite/calls")
    public JsonNode marketCalls(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size,
                                @RequestParam(defaultValue = "") String ticker) {
        validatePage(page, size);
        if (!ticker.matches("[A-Za-z0-9]{0,12}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bộ lọc lịch sử dự báo không hợp lệ");
        return call(HttpMethod.GET, "/api/market-suite/calls?page=" + page + "&size=" + size + "&ticker=" + ticker, null);
    }

    @GetMapping("/market-suite/{version:[a-z0-9-]+}/tasks/{task:[a-z0-9_]+}")
    public JsonNode marketReport(@PathVariable String version, @PathVariable String task) {
        return call(HttpMethod.GET, "/api/market-suite/" + version + "/tasks/" + task, null);
    }

    @GetMapping("/market-suite/{version:[a-z0-9-]+}/prediction/{ticker:[A-Z0-9]+}")
    public JsonNode marketPrediction(@PathVariable String version, @PathVariable String ticker) {
        return call(HttpMethod.GET, "/api/market-suite/" + version + "/prediction/" + ticker, null);
    }

    @GetMapping("/market-suite/{version:[a-z0-9-]+}/events")
    public JsonNode marketEvents(@PathVariable String version) {
        return call(HttpMethod.GET, "/api/market-suite/" + version + "/events", null);
    }

    @PostMapping("/market-suite/{version:[a-z0-9-]+}/{action:publish|disable|backup|restore}")
    public JsonNode marketAction(@PathVariable String version, @PathVariable String action,
                                @Valid @RequestBody Operation operation, Principal principal) {
        return call(HttpMethod.POST, "/api/market-suite/" + version + "/" + action,
                Map.of("reason", operation.reason().strip(), "actor", principal.getName()));
    }

    @GetMapping("/publications")
    public Page<AdminPublication> publications(
            @RequestParam(defaultValue = "") String symbol, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        if (!symbol.matches("[A-Za-z0-9]{0,12}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã chứng khoán không hợp lệ");
        return publications.managed(symbol, page, size);
    }

    public record Visibility(@jakarta.validation.constraints.NotNull Boolean visible) {}

    @GetMapping("/market-suite/{version:[a-z0-9-]+}/prediction/{ticker:[A-Z0-9]+}/visibility")
    public Visibility visibility(@PathVariable String version, @PathVariable String ticker) {
        return new Visibility(publications.visible(publications.security(ticker, null), version));
    }

    @PutMapping("/market-suite/{version:[a-z0-9-]+}/prediction/{ticker:[A-Z0-9]+}/visibility")
    public Visibility setVisibility(@PathVariable String version, @PathVariable String ticker,
                                   @Valid @RequestBody Visibility request, Principal principal, @RequestParam(required = false) String exchange) {
        var security = publications.security(ticker, exchange);
        if (!request.visible()) {
            publications.hide(security, version, principal.getName());
        } else if (!publications.visible(security, version) && !publications.restore(security, version, principal.getName())) {
            if (exchange != null)
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chưa có bản dự báo đã lưu cho mã và sàn này");
            publications.show(security, version, ticker, marketPrediction(version, ticker), principal.getName());
        }
        return new Visibility(publications.visible(security, version));
    }

    @GetMapping("/jobs")
    public JsonNode jobs() { return call(HttpMethod.GET, "/api/jobs", null); }

    @GetMapping("/jobs/{id:[a-f0-9]{16}}")
    public JsonNode job(@PathVariable String id) { return call(HttpMethod.GET, "/api/jobs/" + id, null); }

    @PostMapping("/jobs/{id:[a-f0-9]{16}}/cancel")
    public JsonNode cancel(@PathVariable String id) { return call(HttpMethod.POST, "/api/jobs/" + id + "/cancel", null); }

    @PostMapping("/pipeline")
    public JsonNode train(@Valid @RequestBody Operation operation, Principal principal) {
        return trainMarketSuite(operation, principal);
    }

    @GetMapping("/auto")
    public JsonNode schedule() { return call(HttpMethod.GET, "/api/auto", null); }

    @PutMapping("/auto")
    public JsonNode schedule(@Valid @RequestBody Schedule schedule) {
        return call(HttpMethod.PUT, "/api/auto", Map.of("enabled", schedule.enabled(), "mode", schedule.mode() == null ? "canonical" : schedule.mode(), "interval_minutes", 5));
    }

    @GetMapping("/models")
    public JsonNode models() { return call(HttpMethod.GET, "/api/models", null); }

    @GetMapping("/options")
    public JsonNode options() { return call(HttpMethod.GET, "/api/options", null); }

    @GetMapping("/experiments/{id:[a-f0-9]{16}}")
    public JsonNode experiment(@PathVariable String id) {
        return call(HttpMethod.GET, "/api/experiments/" + id, null);
    }

    @GetMapping("/models/{id:[a-f0-9]{16}}/details")
    public JsonNode modelDetails(@PathVariable String id) {
        return call(HttpMethod.GET, "/api/models/" + id + "/details", null);
    }

    @PostMapping("/models/{id:[a-f0-9]{16}}/{action:publish|disable|backup|restore}")
    public JsonNode changeModel(@PathVariable String id, @PathVariable String action,
                                @Valid @RequestBody Operation operation, Principal principal) {
        return call(HttpMethod.POST, "/api/models/" + id + "/" + action,
                Map.of("reason", operation.reason().strip(), "actor", principal.getName()));
    }

    private JsonNode call(HttpMethod method, String path, Object body) {
        if (token.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Thiếu cấu hình Local AI");
        try {
            var request = client.method(method).uri(path).headers(headers -> headers.setBearerAuth(token));
            if (body != null) request.body(body);
            return request.retrieve().body(JsonNode.class);
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 409)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Trạng thái tác vụ đã thay đổi");
            if (error.getStatusCode().value() == 404)
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy bản ghi Local AI");
            if (error.getStatusCode().value() == 400 || error.getStatusCode().value() == 422)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dữ liệu yêu cầu Local AI không hợp lệ");
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Local AI trả HTTP " + error.getStatusCode().value());
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Không kết nối được Local AI");
        }
    }
}
