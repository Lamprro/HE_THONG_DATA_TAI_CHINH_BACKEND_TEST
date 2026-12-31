package com.hethongdata.taichinh.controller.admin;

import com.hethongdata.taichinh.dto.market.MarketDataDtos.*;
import com.hethongdata.taichinh.service.market.*;
import com.hethongdata.taichinh.service.macro.MacroCoverageService;
import com.hethongdata.taichinh.service.macro.MacroJobCatalogService;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Admin entry points for stored market data and native market catalogs. */
@RestController
@RequestMapping("/api/admin")
public class MarketDataAdminController {
    private final MarketDataReadService reads;
    private final IndexJobProvisioningService indexJobs;
    private final MacroJobCatalogService macroJobs;
    private final MacroCoverageService macroCoverage;

    public MarketDataAdminController(MarketDataReadService reads,
            IndexJobProvisioningService indexJobs, MacroJobCatalogService macroJobs, MacroCoverageService macroCoverage) {
        this.reads = reads;
        this.indexJobs = indexJobs;
        this.macroJobs = macroJobs;
        this.macroCoverage = macroCoverage;
    }

    @GetMapping("/market-prices/{symbol}")
    public Page<MarketPriceResponse> canonicalPrices(@PathVariable String symbol,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String interval,
            @RequestParam(required = false) String exchange) {
        return reads.securityPrices(symbol, exchange, safePage(page), safeSize(size), interval).map(MarketPriceResponse::from);
    }

    @PostMapping("/market-indices/catalog/seed")
    public ResponseEntity<Map<String, Integer>> seed() {
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("jobs", indexJobs.seed()));
    }

    @GetMapping("/market-indices")
    public Page<MarketIndexResponse> indices(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return reads.indices(safePage(page), safeSize(size)).map(MarketIndexResponse::from);
    }

    @GetMapping("/market-indices/{code}/prices")
    public Page<IndexPriceResponse> canonicalPrices(@PathVariable String code,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return reads.indexPrices(code, safePage(page), safeSize(size)).map(IndexPriceResponse::from);
    }

    @GetMapping("/market-indices/{code}/memberships")
    public Page<SecurityIndexMembershipResponse> memberships(@PathVariable String code,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return reads.memberships(code, safePage(page), safeSize(size)).map(SecurityIndexMembershipResponse::from);
    }

    @PostMapping("/macro/jobs/seed")
    public Map<String, Object> seedMacroJobs() { return macroJobs.seed(); }

    @GetMapping("/macro/coverage")
    public List<Map<String, Object>> coverage() {
        return macroCoverage.coverage();
    }

    private static int safePage(int page) { return Math.max(0, page); }
    private static int safeSize(int size) { return Math.max(1, Math.min(size, 500)); }
}
