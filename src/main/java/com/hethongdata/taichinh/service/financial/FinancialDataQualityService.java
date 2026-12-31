package com.hethongdata.taichinh.service.financial;

import com.hethongdata.taichinh.repository.jpa.financial.FinancialQualityQueryRepository;
import com.hethongdata.taichinh.service.user.UserReadSupport;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.springframework.stereotype.Service;

/** Reports coverage and gaps in canonical financial and market data. */
@Service
public class FinancialDataQualityService {
 private final FinancialQualityQueryRepository qualityRepo;

 private final UserReadSupport read;

 public FinancialDataQualityService(FinancialQualityQueryRepository qualityRepo, UserReadSupport read) {
  this.qualityRepo = qualityRepo;
  this.read = read;
 }

 public Map<String, Object> status(String symbol) {
  validateSymbol(symbol);
  var counts = qualityRepo.findStatementStatusCounts(symbol);
  return Map.of(
      "symbol", symbol,
      "canonical", counts,
      "trainingReadiness", "REQUIRES_VALUE_VINTAGE_REVIEW",
      "serverTime", java.time.Instant.now().toString());
 }

 public List<Map<String, Object>> coverage() {
  return qualityRepo.findCoverage().stream().map(row -> {
   Map<String, Object> result = new LinkedHashMap<>(row);
   result.put("trainingStatus", "REQUIRES_VALUE_VINTAGE_REVIEW");
   return result;
  }).toList();
 }

 public Map<String, Object> gaps(String symbol, String type, LocalDate from, LocalDate to) {
  return gaps(symbol, null, type, null, from, to);
 }

 public Map<String, Object> gaps(String symbol, String exchange, String type, LocalDate from, LocalDate to) {
  return gaps(symbol, exchange, type, null, from, to);
 }

 public Map<String, Object> gaps(String symbol, String exchange, String type, String statementType, LocalDate from, LocalDate to) {
  validateSymbol(symbol);
  String gapType = (type == null || type.isBlank()) ? "PRICE" : type.trim().toUpperCase();
  if (gapType.startsWith("STATEMENT:") && (statementType == null || statementType.isBlank())) {
   statementType = gapType.substring("STATEMENT:".length()).trim();
   gapType = "STATEMENT";
  }
  UserReadSupport.option(gapType, Set.of("PRICE", "STATEMENT", "METRIC"));
  statementType = UserReadSupport.option(statementType, Set.of("BALANCE_SHEET", "INCOME_STATEMENT", "CASH_FLOW"));
  ZoneId vnZone = ZoneId.of("Asia/Ho_Chi_Minh");
  LocalDate end = (to != null) ? to : LocalDate.now(vnZone);
  LocalDate start = (from != null) ? from : end.minusYears(1);

  var listing = read.resolve(symbol, exchange);
  UUID securityId = UUID.fromString(listing.get("id").toString());
  String listedOn = listing.get("exchange").toString();

  if ("PRICE".equals(gapType)) {
   List<LocalDate> calendar = qualityRepo.findVNIndexCalendar(start, end);
   if (calendar.isEmpty()) {
    calendar = qualityRepo.findFallbackCalendar(start, end);
   }

   Set<LocalDate> existing = qualityRepo.findExistingPriceDates(securityId, start, end);
   List<String> missingDates = new ArrayList<>();
   List<Map<String, Object>> gapList = new ArrayList<>();
   for (LocalDate d : calendar) {
    if (!existing.contains(d)) {
     missingDates.add(d.toString());
     gapList.add(Map.of("date", d.toString(), "exchange", listedOn, "reason", "MISSING_CANONICAL_DAILY_PRICE"));
    }
   }

   Map<String, Object> resp = new LinkedHashMap<>();
   resp.put("symbol", symbol);
   resp.put("exchange", listedOn);
   resp.put("type", "PRICE");
   resp.put("from", start.toString());
   resp.put("to", end.toString());
   resp.put("totalCalendarDays", calendar.size());
   resp.put("presentDays", existing.size());
   resp.put("missingCount", missingDates.size());
   resp.put("missingDates", missingDates);
   resp.put("gaps", gapList);
   return resp;
  } else if ("STATEMENT".equals(gapType)) {
   Set<UUID> presentPeriodIds = qualityRepo.findPresentPeriodIds(securityId, statementType);
   List<Map<String, Object>> periodRows = qualityRepo.findPeriodRows(start, end);

   List<Map<String, Object>> gapList = new ArrayList<>();
   for (var row : periodRows) {
    UUID pid = (UUID) row.get("id");
    if (!presentPeriodIds.contains(pid)) {
     Map<String, Object> gap = new LinkedHashMap<>();
     gap.put("periodId", pid.toString());
     gap.put("fiscalYear", row.get("fiscal_year"));
     gap.put("periodType", row.get("period_type"));
     gap.put("endDate", row.get("end_date").toString());
     gap.put("exchange", listedOn);
     gap.put("reason", statementType != null && !statementType.isBlank()
         ? "MISSING_CANONICAL_" + statementType.trim().toUpperCase()
         : "MISSING_CANONICAL_STATEMENT");
     gapList.add(gap);
    }
   }

   Map<String, Object> resp = new LinkedHashMap<>();
   resp.put("symbol", symbol);
   resp.put("exchange", listedOn);
   resp.put("type", "STATEMENT");
   if (statementType != null && !statementType.isBlank()) resp.put("statementType", statementType.trim().toUpperCase());
   resp.put("from", start.toString());
   resp.put("to", end.toString());
   resp.put("totalPeriods", periodRows.size());
   resp.put("missingCount", gapList.size());
   resp.put("gaps", gapList);
   return resp;
  } else {
   List<Map<String, Object>> metricRows = qualityRepo.findMissingMetricRows(start, end, securityId).stream().map(row -> {
    Map<String, Object> gap = new LinkedHashMap<>(row);
    gap.put("exchange", listedOn);
    return gap;
   }).toList();
   int totalPeriods = qualityRepo.countTotalFinancialPeriods(start, end);

   Map<String, Object> resp = new LinkedHashMap<>();
   resp.put("symbol", symbol);
   resp.put("exchange", listedOn);
   resp.put("type", "METRIC");
   resp.put("from", start.toString());
   resp.put("to", end.toString());
   resp.put("totalPeriods", totalPeriods);
   resp.put("missingCount", metricRows.size());
   resp.put("gaps", metricRows);
   return resp;
  }
 }

 private static void validateSymbol(String symbol) {
  if (symbol == null || !symbol.matches("[A-Z0-9._-]{1,20}")) throw new IllegalArgumentException("Invalid symbol");
 }
}
