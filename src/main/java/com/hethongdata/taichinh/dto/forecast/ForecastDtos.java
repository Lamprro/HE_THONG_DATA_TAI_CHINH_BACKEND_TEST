package com.hethongdata.taichinh.dto.forecast;

import jakarta.validation.constraints.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Explicit admin contracts. JSON is reserved for snapshots and versioned model output. */
public final class ForecastDtos {
  private ForecastDtos() {}

  public record SourcePoint(
      String id,
      String domain,
      String code,
      BigDecimal value,
      String unit,
      LocalDate periodStart,
      LocalDate periodEnd,
      String periodType,
      String scope,
      String availableAt,
      String periodBasis,
      JsonNode metadataProvenance) {
    public SourcePoint(String id, String domain, String code, BigDecimal value, String unit,
        LocalDate periodStart, LocalDate periodEnd, String periodType, String scope, String availableAt) {
      this(id,domain,code,value,unit,periodStart,periodEnd,periodType,scope,availableAt,"UNKNOWN",null);
    }
  }

  public record DerivedMetric(
      String code, BigDecimal value, String unit, String formula, List<String> sourcePointIds) {}

  @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record MacroSeriesCoverage(String code, String frequency, LocalDate latestDate,
      long observationCount, long sentObservationCount, String status, boolean missing, boolean stale) {}

  public record Coverage(
      int financialPeriods, int marketSessions, int macroObservations, List<String> limitations,
      List<MacroSeriesCoverage> macroSeries) {}

  public record Preview(
      boolean eligible,
      String snapshotHash,
      LocalDate forecastPeriodStart,
      LocalDate forecastPeriodEnd,
      Coverage coverage,
      List<String> issues,
      JsonNode input,
      JsonNode responseSchema) {}

  public record Result(
      UUID id,
      UUID runId,
      UUID companyId,
      UUID securityId,
      LocalDate asOfDate,
      LocalDate forecastPeriodStart,
      LocalDate forecastPeriodEnd,
      String targetScope,
      String qualityStatus,
      JsonNode data) {}

  public record Outcome(String status, UUID runId, UUID resultId, List<String> issues) {}

  public record Run(
      UUID id,
      String status,
      String taskCode,
      UUID companyId,
      UUID securityId,
      String provider,
      String modelName,
      Integer httpStatus,
      Integer inputTokens,
      Integer outputTokens,
      Integer latencyMs,
      String errorMessage,
      java.time.Instant createdAt,
      JsonNode request,
      JsonNode response,
      List<JsonNode> attempts,
      List<JsonNode> validations,
      List<String> errors,
      UUID validationRoundId) {}

  public record MetricCalculation(
      ForecastRequest request,
      List<DerivedMetric> metrics,
      List<String> limitations,
      int inserted) {}

  public record Configuration(
      boolean adminTokenConfigured,
      boolean providerConfigured,
      boolean schedulerEnabled,
      Set<ForecastRequest.Target> supportedTargets,
      String taskCode,
      String templateVersion) {}

  public record SecurityOption(
      UUID securityId, UUID companyId, String symbol, String companyName) {}

  public record SeedResponse(int inserted) {}

  public record TemplateStateRequest(@jakarta.validation.constraints.NotNull Boolean enabled) {}

  public record TemplateState(UUID id, boolean enabled) {}

  public record TemplateSummary(
      UUID id, String version, boolean enabled, String checksum, String description) {}

  public record StoredMetric(
      UUID id,
      String code,
      BigDecimal value,
      String unit,
      LocalDate asOfDate,
      boolean derived,
      boolean canonical,
      String qualityStatus,
      String calculationVersion,
      JsonNode provenance) {}

  public record ForecastRequest(
      @NotNull UUID securityId,
      @NotNull LocalDate asOfDate,
      @Min(1) @Max(8) int horizonQuarters,
      @NotEmpty @Size(max = 6) Set<Target> targets,
      boolean requireMacro,
      LocalDate forecastPeriodEnd) {
    public ForecastRequest(UUID securityId, LocalDate asOfDate, int horizonQuarters,
        Set<Target> targets, boolean requireMacro) {
      this(securityId, asOfDate, horizonQuarters, targets, requireMacro, null);
    }

    public String targetScope() {
      return targets.stream().map(Enum::name).sorted().collect(java.util.stream.Collectors.joining(","));
    }
    public enum Target {
      NET_PROFIT_AFTER_TAX,
      PRETAX_PROFIT,
      TOTAL_ASSETS,
      OWNERS_EQUITY,
      LIABILITIES,
      STOCK_PRICE;

      public boolean matches(String domain, String code) {
        if (this == STOCK_PRICE) return "MARKET".equals(domain) && "CLOSE".equals(code);
        String expectedDomain =
            this == NET_PROFIT_AFTER_TAX || this == PRETAX_PROFIT
                ? "INCOME_STATEMENT"
                : "BALANCE_SHEET";
        return expectedDomain.equals(domain) && name().equals(code);
      }
    }
  }
}
