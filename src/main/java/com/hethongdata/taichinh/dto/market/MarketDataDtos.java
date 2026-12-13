package com.hethongdata.taichinh.dto.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.entity.IndexPriceEntity;
import com.hethongdata.taichinh.entity.MarketIndexEntity;
import com.hethongdata.taichinh.entity.MarketPriceEntity;
import com.hethongdata.taichinh.entity.SecurityIndexMembershipEntity;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class MarketDataDtos {
    private MarketDataDtos() {}

    public record MarketPriceResponse(
            Long id, UUID securityId, BigDecimal openPrice,
            BigDecimal highPrice, BigDecimal lowPrice, BigDecimal closePrice,
            BigDecimal adjustedClose, BigDecimal referencePrice, BigDecimal ceilingPrice,
            BigDecimal floorPrice, BigDecimal volume, BigDecimal tradingValue,
            BigDecimal foreignBuyVolume, BigDecimal foreignSellVolume, Long dataSourceId,
            UUID rawPayloadId, UUID dataVersionId, Boolean isCanonical,
            Instant createdAt, Instant updatedAt, Instant priceTimestamp,
            String intervalCode, String priceBasis, Instant firstSeenAt,
            JsonNode priceMetadata, String currency, String priceUnit) {
        public static MarketPriceResponse from(MarketPriceEntity entity) {
            return new MarketPriceResponse(
                    entity.getId(), entity.getSecurityId(), entity.getOpenPrice(),
                    entity.getHighPrice(), entity.getLowPrice(), entity.getClosePrice(),
                    entity.getAdjustedClose(), entity.getReferencePrice(), entity.getCeilingPrice(),
                    entity.getFloorPrice(), entity.getVolume(), entity.getTradingValue(),
                    entity.getForeignBuyVolume(), entity.getForeignSellVolume(), entity.getDataSourceId(),
                    entity.getRawPayloadId(), entity.getDataVersionId(), entity.getIsCanonical(),
                    entity.getCreatedAt(), entity.getUpdatedAt(), entity.getPriceTimestamp(),
                    entity.getIntervalCode(), entity.getPriceBasis(), entity.getFirstSeenAt(),
                    entity.getPriceMetadata(), entity.getCurrency(), entity.getPriceUnit());
        }
    }

    public record IndexPriceResponse(
            Long id, UUID marketIndexId, BigDecimal openValue,
            BigDecimal highValue, BigDecimal lowValue, BigDecimal closeValue,
            BigDecimal volume, BigDecimal tradingValue, Long dataSourceId,
            UUID rawPayloadId, UUID dataVersionId, Boolean isCanonical,
            Instant createdAt, Instant priceTimestamp, String intervalCode) {
        public static IndexPriceResponse from(IndexPriceEntity entity) {
            return new IndexPriceResponse(
                    entity.getId(), entity.getMarketIndexId(), entity.getOpenValue(),
                    entity.getHighValue(), entity.getLowValue(), entity.getCloseValue(),
                    entity.getVolume(), entity.getTradingValue(), entity.getDataSourceId(),
                    entity.getRawPayloadId(), entity.getDataVersionId(), entity.getIsCanonical(),
                    entity.getCreatedAt(), entity.getPriceTimestamp(), entity.getIntervalCode());
        }
    }

    public record MarketIndexResponse(
            UUID id, String code, String name,
            String exchange, String currency, String description,
            Boolean isBenchmark, Boolean isActive, Instant createdAt) {
        public static MarketIndexResponse from(MarketIndexEntity entity) {
            return new MarketIndexResponse(
                    entity.getId(), entity.getCode(), entity.getName(),
                    entity.getExchange(), entity.getCurrency(), entity.getDescription(),
                    entity.getIsBenchmark(), entity.getIsActive(), entity.getCreatedAt());
        }
    }

    public record SecurityIndexMembershipResponse(
            UUID id, UUID securityId, UUID marketIndexId,
            LocalDate effectiveFrom, LocalDate effectiveTo, BigDecimal weight,
            Instant createdAt) {
        public static SecurityIndexMembershipResponse from(SecurityIndexMembershipEntity entity) {
            return new SecurityIndexMembershipResponse(
                    entity.getId(), entity.getSecurityId(), entity.getMarketIndexId(),
                    entity.getEffectiveFrom(), entity.getEffectiveTo(), entity.getWeight(),
                    entity.getCreatedAt());
        }
    }
}
