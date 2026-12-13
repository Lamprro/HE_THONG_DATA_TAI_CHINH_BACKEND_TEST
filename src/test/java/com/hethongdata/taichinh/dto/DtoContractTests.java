package com.hethongdata.taichinh.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.*;
import com.hethongdata.taichinh.dto.market.MarketDataDtos.*;
import com.hethongdata.taichinh.dto.validation.ValidationDtos.*;
import com.hethongdata.taichinh.entity.*;
import com.hethongdata.taichinh.entity.validation.*;
import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DtoContractTests {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test
    void adminResponsesKeepTheExistingJsonContract() throws Exception {
        compare(MarketPriceEntity.class, MarketPriceResponse::from);
        compare(IndexPriceEntity.class, IndexPriceResponse::from);
        compare(MarketIndexEntity.class, MarketIndexResponse::from);
        compare(SecurityIndexMembershipEntity.class, SecurityIndexMembershipResponse::from);
        compare(ValidationRuleEntity.class, ValidationRuleResponse::from);
        compare(ValidationResultEntity.class, ValidationResultResponse::from);
        compare(DataVersionEntity.class, DataVersionResponse::from);
    }

    private <T> void compare(Class<T> type, Function<T, ?> convert) throws Exception {
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        T entity = constructor.newInstance();
        int n = 0;
        for (var field : type.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            n++;
            Object value = switch (field.getType().getSimpleName()) {
                case "String" -> field.getName();
                case "UUID" -> UUID.randomUUID();
                case "Long" -> (long) n;
                case "BigDecimal" -> BigDecimal.valueOf(n, 2);
                case "Instant" -> Instant.ofEpochSecond(n);
                case "LocalDate" -> LocalDate.ofEpochDay(n);
                case "Boolean" -> n % 2 == 0;
                case "JsonNode" -> json.createObjectNode().put("key", n);
                default -> throw new AssertionError(field);
            };
            field.set(entity, value);
        }
        Object response = convert.apply(entity);
        assertThat(response.getClass().isRecord()).isTrue();
        assertThat(json.writeValueAsString(response)).as(type.getName())
                .isEqualToIgnoringWhitespace(json.writeValueAsString(entity));
    }

    @Test
    void ingestionRequestsRetainValidationAndOptionalFields() throws Exception {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var request = json.readValue("""
                    {"operation":"QUOTE","provider":"vnstock","symbol":"VNM"}
                    """, ManualIngestionRequest.class);
            assertThat(request.symbol()).isEqualTo("VNM");
            assertThat(request.safeParameters()).isEmpty();
            assertThat(validator.validate(request)).isEmpty();
            assertThat(validator.validate(json.readValue("{}", ManualIngestionRequest.class))).hasSize(1);
            assertThat(validator.validate(json.readValue("{}", CreateIngestionJobRequest.class))).hasSize(5);
            assertThat(validator.validate(json.readValue("{}", UpdateIngestionJobActivationRequest.class))).hasSize(1);
        }
    }
}
