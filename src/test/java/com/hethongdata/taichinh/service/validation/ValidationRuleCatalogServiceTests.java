package com.hethongdata.taichinh.service.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.entity.validation.ValidationRuleEntity;
import com.hethongdata.taichinh.repository.jpa.validation.ValidationRuleJpaRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ValidationRuleCatalogServiceTests {

  @Test
  void updateNormalizesSeverityUpdatesFieldsAndRejectsInvalidSeverity() throws Exception {
    var mapper = new ObjectMapper();
    var repo = mock(ValidationRuleJpaRepository.class);
    var service = new ValidationRuleCatalogService(repo, mapper);

    var entity = ValidationRuleEntity.create(
        "PRICE_NON_NEGATIVE",
        "Non-negative price",
        "MARKET_PRICE",
        "ERROR",
        "VALUE_CHECK",
        mapper.readTree("{\"min\":0}"),
        "Initial description",
        "PRICE_NON_NEGATIVE");
    when(repo.findById(1L)).thenReturn(Optional.of(entity));
    when(repo.save(any(ValidationRuleEntity.class))).thenAnswer(inv -> inv.getArgument(0));

    var updated = service.update(
        1L,
        "Updated price rule",
        "critical",
        "Updated desc",
        false,
        mapper.readTree("{\"min\":1}"));

    assertThat(updated.getName()).isEqualTo("Updated price rule");
    assertThat(updated.getSeverity()).isEqualTo("CRITICAL");
    assertThat(updated.getDescription()).isEqualTo("Updated desc");
    assertThat(updated.getIsActive()).isFalse();
    assertThat(updated.getRuleConfig().path("min").asInt()).isEqualTo(1);
    verify(repo).save(entity);

    assertThatThrownBy(() -> service.update(1L, "X", "BAD_LEVEL", null, null, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("CRITICAL");
  }
}
