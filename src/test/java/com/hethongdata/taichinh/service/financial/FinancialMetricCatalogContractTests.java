package com.hethongdata.taichinh.service.financial;

import com.hethongdata.taichinh.dto.forecast.ForecastDtos.SourcePoint;
import com.hethongdata.taichinh.entity.MetricDefinitionEntity;
import com.hethongdata.taichinh.repository.jpa.financial.MetricDefinitionJpaRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FinancialMetricCatalogContractTests {
    @Test void seedCatalogMatchesCalculatorAndRefreshesExistingDefinitions() {
        var repository = mock(MetricDefinitionJpaRepository.class);
        var rows = new HashMap<String,MetricDefinitionEntity>();
        var stale = MetricDefinitionEntity.create("LIABILITIES_TO_ASSETS", "old", "LEVERAGE", "old", "LIABILITIES / TOTAL_ASSETS", "x", false);
        rows.put(stale.getCode(), stale);
        when(repository.findByCode(anyString())).thenAnswer(inv -> Optional.ofNullable(rows.get(inv.<String>getArgument(0))));
        when(repository.save(any(MetricDefinitionEntity.class))).thenAnswer(inv -> {
            var entity = inv.<MetricDefinitionEntity>getArgument(0);
            rows.put(entity.getCode(),entity); return entity;
        });
        var workflow = new FinancialMetricWorkflowService(null,null,null,null,null,null,null,null,repository);
        assertThat(workflow.seedCatalog()).isEqualTo(16);
        assertThat(workflow.seedCatalog()).isEqualTo(16);
        assertThat(rows).hasSize(16);
        verify(repository,times(15)).save(any(MetricDefinitionEntity.class));
        assertThat(rows.get(stale.getCode())).isSameAs(stale);
        var ratios = new FinancialRatioCalculator().calculate(List.of(point("TOTAL_ASSETS","100"),point("LIABILITIES","60"),point("OWNERS_EQUITY","40")));
        assertThat(ratios).hasSize(3);
        for (var metric : ratios) {
            var definition = rows.get(metric.code());
            assertThat(definition.getUnit()).isEqualTo(metric.unit());
            assertThat(definition.getFormula()).isEqualTo(metric.formula());
            assertThat(metric.value()).isEqualByComparingTo(switch (metric.code()) {
                case "LIABILITIES_TO_ASSETS" -> "60";
                case "EQUITY_TO_ASSETS" -> "40";
                case "LIABILITIES_TO_EQUITY" -> "1.5";
                default -> throw new AssertionError(metric.code());
            });
        }
    }

    private SourcePoint point(String code,String value) {
        return new SourcePoint(code,"BALANCE_SHEET",code,new BigDecimal(value),"VND",LocalDate.of(2016,1,1),LocalDate.of(2016,3,31),"Q1","UNKNOWN",null);
    }
}
