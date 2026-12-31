package com.hethongdata.taichinh.service.financial;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.dto.forecast.ForecastDtos.DerivedMetric;
import com.hethongdata.taichinh.dto.forecast.ForecastDtos.SourcePoint;
import com.hethongdata.taichinh.repository.jpa.financial.FinancialMetricJpaRepository;
import com.hethongdata.taichinh.service.ingestion.ChecksumService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Derives and stores ratios and year-on-year growth for actual reported quarters. */
@Service
public class HistoricalFinancialMetricService {
    /** exchange is needed only when the symbol is listed on more than one. */
    public record Request(String symbol,LocalDate startDate,LocalDate endDate,String exchange) {
        public Request(String symbol,LocalDate startDate,LocalDate endDate) {this(symbol,startDate,endDate,null);}
    }
    public record Result(int sourceStatements,int inserted,int unchanged) {}
    private record Actual(UUID statement,UUID company,UUID security,UUID period,Long source,
            UUID raw,UUID version,String type,String scope,String basis,SourcePoint point) {}
    /** One value, or a null value with the reason; prior is set only for year-on-year growth. */
    private record Outcome(String code,BigDecimal value,String reason,String unit,String formula,
            List<SourcePoint> inputs,Actual prior,String quality) {}
    private static final List<FinancialRatioCalculator.Formula> INCOME_FORMULAS=List.of(
            new FinancialRatioCalculator.Formula("NET_MARGIN","NET_PROFIT_AFTER_TAX","NET_SALES","%"),
            new FinancialRatioCalculator.Formula("GROSS_MARGIN","GROSS_PROFIT","NET_SALES","%"),
            new FinancialRatioCalculator.Formula("OPERATING_MARGIN","NET_PROFIT_FROM_OPERATING_ACTIVITIES","NET_SALES","%"));
    private static final Map<String,String> GROWTH_ITEMS=new TreeMap<>(Map.of(
            "REVENUE_GROWTH_YOY","NET_SALES","NET_INCOME_GROWTH_YOY","NET_PROFIT_AFTER_TAX"));

    private final FinancialMetricJpaRepository metricRepo;
    private final FinancialRatioCalculator balance;
    private final ObjectMapper mapper;
    private final ChecksumService hashes;

    public HistoricalFinancialMetricService(FinancialMetricJpaRepository metricRepo,FinancialRatioCalculator balance,
            ObjectMapper mapper,ChecksumService hashes) {
        this.metricRepo=metricRepo;this.balance=balance;this.mapper=mapper;this.hashes=hashes;
    }

    @Transactional
    public Result calculate(Request request) {
        if (request.symbol()==null || request.symbol().isBlank() || request.startDate()==null
                || request.endDate()==null || request.startDate().isAfter(request.endDate())
                || request.endDate().isAfter(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))))
            throw new IllegalArgumentException("Choose a security and a valid actual-data date range");
        var securities=request.exchange()==null || request.exchange().isBlank()
                ? metricRepo.findSecurityCompanyBySymbol(request.symbol())
                : metricRepo.findSecurityCompany(request.symbol(),request.exchange().trim());
        if (securities.size()>1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Security is ambiguous; specify exchange");
        if (securities.size()!=1) throw new IllegalArgumentException("Unknown security");
        UUID security=(UUID)securities.getFirst().get("id");
        UUID company=(UUID)securities.getFirst().get("company_id");
        metricRepo.lockCompanyForUpdate(company);
        // One extra year supplies only the comparison base for year-on-year growth.
        var actualRows=metricRepo.findStatementItemActuals(security,request.startDate().minusYears(1),request.endDate());
        var rows=actualRows.stream().map(r->new Actual(
                (UUID)r.get("id"),(UUID)r.get("company_id"),(UUID)r.get("security_id"),
                (UUID)r.get("financial_period_id"),(Long)r.get("data_source_id"),(UUID)r.get("raw_payload_id"),(UUID)r.get("data_version_id"),
                (String)r.get("statement_type"),(String)r.get("report_scope"),(String)r.get("period_basis"),
                new SourcePoint("FSI:"+r.get("item_id"), (String)r.get("statement_type"), (String)r.get("item_code"),
                        (BigDecimal)r.get("amount"), ((String)r.get("currency")).trim(),
                        ((java.sql.Date)r.get("start_date")).toLocalDate(), ((java.sql.Date)r.get("end_date")).toLocalDate(),
                        (String)r.get("period_type"), (String)r.get("report_scope"), (String)r.get("available"))
        )).toList();
        var groups=new LinkedHashMap<UUID,List<Actual>>();
        for (var row:rows) groups.computeIfAbsent(row.statement(),ignored->new ArrayList<>()).add(row);
        int statements=0,inserted=0,unchanged=0;
        for (var group:groups.values()) {
            Actual source=group.getFirst();
            if (source.point().periodEnd().isBefore(request.startDate())) continue;
            statements++;
            // The canonical index is company/date based, so ambiguous multiple report scopes
            // cannot compete silently for a single derived ratio slot.
            long scopes=groups.values().stream().map(List::getFirst).filter(s->s.type().equals(source.type())
                    && s.point().periodEnd().equals(source.point().periodEnd())).count();
            if (scopes!=1) continue;
            for (var outcome:outcomes(group,groups.values())) {
                var snapshot=mapper.createObjectNode().put("calculationVersion","historical-actual-ratios-v1")
                        .put("statementId",source.statement().toString()).put("sourceRawId",source.raw().toString())
                        .put("formula",outcome.formula()).put("outputUnit",outcome.unit())
                        .put("reportScope",source.scope())
                        .put("limitation",outcome.prior()==null
                                ? "Provider report scope/publication/standalone-vs-cumulative basis may be unknown; ratios use one statement only. Not point-in-time backtest data."
                                : "Same quarter one year apart, same scope and stored period basis; a cumulative or standalone basis may be unknown. Not point-in-time backtest data.");
                if (outcome.prior()!=null) snapshot.put("priorStatementId",outcome.prior().statement().toString());
                if (outcome.reason()!=null) snapshot.put("reason",outcome.reason());
                snapshot.set("inputs",mapper.valueToTree(outcome.inputs()));
                String key=hashes.sha256("historical-actual-ratios-v1:"+source.statement()+":"+outcome.code()+":"+snapshot);
                Long definition=metricRepo.findMetricDefinitionIdByCode(outcome.code());
                int count=metricRepo.insertHistoricalActualRatio(source.company(),source.security(),source.period(),definition,
                        source.point().periodEnd(),outcome.value(),outcome.reason(),source.source(),source.raw(),source.version(),
                        outcome.quality(),snapshot.toString(),key);
                inserted+=count;unchanged+=count==0?1:0;
                metricRepo.reconcile(company,definition,source.point().periodEnd());
            }
        }
        return new Result(statements,inserted,unchanged);
    }

    private List<Outcome> outcomes(List<Actual> group,Collection<List<Actual>> all) {
        boolean income=!"BALANCE_SHEET".equals(group.getFirst().type());
        var points=group.stream().map(Actual::point).toList();
        var formulas=income ? INCOME_FORMULAS : FinancialRatioCalculator.BALANCE_FORMULAS;
        var out=new ArrayList<Outcome>();
        for (var metric:income ? incomeRatios(points) : balance.calculate(points))
            out.add(new Outcome(metric.code(),metric.value(),null,metric.unit(),metric.formula(),
                    points.stream().filter(p->metric.sourcePointIds().contains(p.id())).toList(),null,"VALID"));
        for (var missing:FinancialRatioCalculator.unavailable(formulas,points,income)) {
            var formula=missing.formula();
            out.add(new Outcome(formula.code(),null,missing.reason(),formula.unit(),formula.text(),
                    points.stream().filter(p->Set.of(formula.numerator(),formula.denominator()).contains(p.code())).toList(),
                    null,"WARNING"));
        }
        if (income) out.addAll(growth(group,all));
        return out;
    }

    /**
     * Quarter against the same quarter one year earlier. Stored as WARNING because the comparability of
     * two provider reports is not certified; forecast inputs therefore keep using single-statement ratios.
     */
    private static List<Outcome> growth(List<Actual> group,Collection<List<Actual>> all) {
        Actual source=group.getFirst();
        var priorGroup=all.stream().filter(g->{
            var p=g.getFirst();
            return p.type().equals(source.type()) && p.scope().equals(source.scope())
                    && p.point().periodType().equals(source.point().periodType())
                    && p.point().periodEnd().equals(source.point().periodEnd().minusYears(1));
        }).findFirst().orElse(List.of());
        Actual prior=priorGroup.isEmpty() ? null : priorGroup.getFirst();
        // An unknown basis is only comparable with the same provider's own convention.
        boolean comparable=prior==null || source.basis().equals(prior.basis())
                && (!"UNKNOWN".equals(source.basis()) || source.source().equals(prior.source()));
        var current=FinancialRatioCalculator.uniqueCodes(group.stream().map(Actual::point).toList());
        var before=FinancialRatioCalculator.uniqueCodes(priorGroup.stream().map(Actual::point).toList());
        var out=new ArrayList<Outcome>();
        GROWTH_ITEMS.forEach((code,item)->{
            var a=current.get(item);var b=before.get(item);
            if (a==null && b==null) return;
            String reason=a==null ? "Không tính được: thiếu số liệu kỳ này"
                    : b==null ? "Không tính được: thiếu số liệu cùng kỳ năm trước"
                    : !comparable ? "Không tính được: hai kỳ khác cơ sở lập báo cáo"
                    : FinancialRatioCalculator.problem(a,b,true);
            BigDecimal value=reason!=null ? null : a.value().subtract(b.value()).multiply(new BigDecimal("100"))
                    .divide(b.value(),8,RoundingMode.HALF_UP);
            out.add(new Outcome(code,value,reason,"%","("+item+" / "+item+" same quarter prior year - 1) * 100",
                    java.util.stream.Stream.of(a,b).filter(Objects::nonNull).toList(),prior,"WARNING"));
        });
        return out;
    }

    static List<DerivedMetric> incomeRatios(List<SourcePoint> points) {
        return FinancialRatioCalculator.ratios(INCOME_FORMULAS,points,true);
    }
}
