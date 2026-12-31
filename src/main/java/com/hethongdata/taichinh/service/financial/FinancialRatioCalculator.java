package com.hethongdata.taichinh.service.financial;

import com.hethongdata.taichinh.dto.forecast.ForecastDtos.*;
import java.math.*;
import java.util.*;
import org.springframework.stereotype.Component;

/**
 * Balance-sheet ratios only; no invented debt, revenue mapping or unverified EPS/share-price
 * scaling.
 */
@Component
public class FinancialRatioCalculator {
  record Formula(String code, String numerator, String denominator, String unit) {
    String text() {
      return numerator + " / " + denominator + ("%".equals(unit) ? " * 100" : "");
    }
  }

  /** A ratio that has at least one reported input but no valid result, with the reason shown to users. */
  record Unavailable(Formula formula, String reason) {}

  static final List<Formula> BALANCE_FORMULAS = List.of(
      new Formula("LIABILITIES_TO_EQUITY", "LIABILITIES", "OWNERS_EQUITY", "x"),
      new Formula("LIABILITIES_TO_ASSETS", "LIABILITIES", "TOTAL_ASSETS", "%"),
      new Formula("EQUITY_TO_ASSETS", "OWNERS_EQUITY", "TOTAL_ASSETS", "%"),
      new Formula("CURRENT_RATIO", "CURRENT_ASSETS", "SHORT_TERM_LIABILITIES", "x"),
      new Formula("CASH_RATIO", "CASH_AND_CASH_EQUIVALENTS", "SHORT_TERM_LIABILITIES", "x"));

  public List<DerivedMetric> calculate(List<SourcePoint> points) {
    var output = new ArrayList<DerivedMetric>();
    var periods = new TreeMap<String, List<SourcePoint>>();
    points.stream()
        .filter(p -> p.domain().equals("BALANCE_SHEET"))
        .forEach(
            p ->
                periods
                    .computeIfAbsent(p.periodEnd() + ":" + p.scope(), k -> new ArrayList<>())
                    .add(p));
    for (var group : periods.values()) output.addAll(ratios(BALANCE_FORMULAS, group, false));
    return List.copyOf(output);
  }

  /** Points must belong to one statement, or to one period and report scope. */
  static List<DerivedMetric> ratios(List<Formula> formulas, List<SourcePoint> points, boolean negativeNumerator) {
    var index = uniqueCodes(points);
    var output = new ArrayList<DerivedMetric>();
    for (var formula : formulas) {
      var a = index.get(formula.numerator());
      var b = index.get(formula.denominator());
      if (problem(a, b, negativeNumerator) != null) continue;
      var factor = "%".equals(formula.unit()) ? new BigDecimal("100") : BigDecimal.ONE;
      output.add(new DerivedMetric(formula.code(),
          a.value().multiply(factor).divide(b.value(), 8, RoundingMode.HALF_UP),
          formula.unit(), formula.text(), List.of(a.id(), b.id())));
    }
    return List.copyOf(output);
  }

  /** Formulas without any reported input do not apply to the statement and are left out. */
  static List<Unavailable> unavailable(List<Formula> formulas, List<SourcePoint> points, boolean negativeNumerator) {
    var index = uniqueCodes(points);
    var output = new ArrayList<Unavailable>();
    for (var formula : formulas) {
      var a = index.get(formula.numerator());
      var b = index.get(formula.denominator());
      String problem = a == null && b == null ? null : problem(a, b, negativeNumerator);
      if (problem != null) output.add(new Unavailable(formula, problem));
    }
    return List.copyOf(output);
  }

  static Map<String, SourcePoint> uniqueCodes(List<SourcePoint> points) {
    var index = new HashMap<String, SourcePoint>();
    var duplicates = new HashSet<String>();
    for (var p : points) if (index.putIfAbsent(p.code(), p) != null) duplicates.add(p.code());
    duplicates.forEach(index::remove);
    return index;
  }

  static String problem(SourcePoint a, SourcePoint b, boolean negativeNumerator) {
    if (a == null || a.value() == null) return "Không tính được: thiếu số liệu tử số";
    if (b == null || b.value() == null) return "Không tính được: thiếu số liệu mẫu số";
    if (b.value().signum() == 0) return "Không tính được: mẫu số bằng 0";
    if (b.value().signum() < 0) return "Không tính được: mẫu số âm";
    if (!negativeNumerator && a.value().signum() < 0) return "Không tính được: tử số âm";
    return a.unit().equals(b.unit()) ? null : "Không tính được: hai số liệu khác đơn vị";
  }
}
