package com.hethongdata.taichinh.repository.jpa.user;

import com.hethongdata.taichinh.entity.MarketPriceEntity;
import com.hethongdata.taichinh.service.user.UserReadSupport;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserMarketQueryRepository extends JpaRepository<MarketPriceEntity, Long>, UserReadOperations {
  String PRICE_FIELDS = """
    p.id as id,p.priceTimestamp as timestamp,cast(function('timezone','Asia/Ho_Chi_Minh',p.priceTimestamp) as LocalDate) as tradingDate,
    p.intervalCode as interval,p.openPrice as open,p.highPrice as high,p.lowPrice as low,p.closePrice as close,
    p.volume as volume,p.tradingValue as tradingValue,p.priceBasis as priceBasis,p.updatedAt as storedAt,
    d.code as sourceCode,d.name as sourceName,p.dataVersionId as versionId,security.currency as currency,'SHARES' as volumeUnit
    """;

  String PRICES = " from MarketPriceEntity p join SecurityEntity security on security.id=p.securityId join DataSourceEntity d on d.id=p.dataSourceId join DataVersionEntity v on v.id=p.dataVersionId and v.status='ACTIVATED' ";

  default UserReadSupport.Page<Map<String, Object>> queryPrices(
      UUID securityId, String interval, Instant start, Instant until, int page, int size, String note) {
    var args = new HashMap<String, Object>();
    args.put("id", securityId);
    args.put("interval", interval);
    args.put("start", start);
    args.put("until", until);
    return page(
        "select " + PRICE_FIELDS,
        PRICES + "where p.securityId=:id and p.isCanonical and p.intervalCode=:interval and p.priceTimestamp>=:start and p.priceTimestamp<:until",
        "order by p.priceTimestamp,p.id",
        args,
        page,
        size,
        500,
        true,
        note,
        "Daily and snapshot series are separate. Amounts use the security currency; volume is shares.");
  }

  default Map<String, Object> findLatestPrice(UUID securityId, String interval) {
    var rows = rows(
        "select " + PRICE_FIELDS + PRICES
            + "where p.securityId=:id and p.isCanonical and p.intervalCode=:interval order by p.priceTimestamp desc,p.id desc limit 1",
        Map.of("id", securityId, "interval", interval));
    return rows.stream().findFirst().orElse(null);
  }

  default List<Map<String, Object>> findOverviewQuotes(String exchange, Instant until) {
    var args = new HashMap<String, Object>();
    args.put("until", until);
    String filter = "";
    if (exchange != null && !exchange.isBlank()) {
      args.put("exchange", exchange);
      filter = " and s.exchange=:exchange";
    }
    return rows(
        """
        select s.symbol as symbol,s.exchange as exchange,s.currency as currency,'SHARES' as volumeUnit,c.legalName as companyName,p.closePrice as close,
        cast(function('timezone','Asia/Ho_Chi_Minh',p.priceTimestamp) as LocalDate) as tradingDate,p.priceTimestamp as timestamp,p.volume as volume,
        d.code as sourceCode,p.priceBasis as priceBasis,previous.closePrice as previousClose,
        case when previous.closePrice>0 and previous.dataSourceId=p.dataSourceId and previous.priceBasis=p.priceBasis and p.priceBasis<>'UNKNOWN'
          then round((p.closePrice/previous.closePrice-1)*100,8) end as changePercent
        from SecurityEntity s join CompanyEntity c on c.id=s.companyId
        left join MarketPriceEntity p on p.id=(
          select m.id from MarketPriceEntity m join DataVersionEntity v on v.id=m.dataVersionId and v.status='ACTIVATED'
          where m.securityId=s.id and m.isCanonical and m.intervalCode='1d' and m.priceTimestamp<:until
          order by m.priceTimestamp desc,m.id desc limit 1)
        left join DataSourceEntity d on d.id=p.dataSourceId
        left join MarketPriceEntity previous on previous.id=(
          select m.id from MarketPriceEntity m join DataVersionEntity v on v.id=m.dataVersionId and v.status='ACTIVATED'
          where m.securityId=s.id and m.isCanonical and m.intervalCode='1d' and m.priceTimestamp<p.priceTimestamp
          order by m.priceTimestamp desc,m.id desc limit 1)
        where s.isActive and c.isActive
        """ + filter + " order by s.symbol,s.exchange,s.id limit 501",
        args);
  }

  default List<Map<String, Object>> findOverviewIndices(Instant until) {
    return rows(
        """
        select i.code as code,i.name as name,i.exchange as exchange,i.currency as currency,'POINTS' as unit,price.closeValue as close,price.priceTimestamp as timestamp,
        cast(function('timezone','Asia/Ho_Chi_Minh',price.priceTimestamp) as LocalDate) as tradingDate,d.code as sourceCode
        from MarketIndexEntity i left join IndexPriceEntity price on price.id=(
          select p.id from IndexPriceEntity p join DataVersionEntity v on v.id=p.dataVersionId and v.status='ACTIVATED'
          where p.marketIndexId=i.id and p.isCanonical and p.intervalCode='1d' and p.priceTimestamp<:until
          order by p.priceTimestamp desc,p.id desc limit 1)
        left join DataSourceEntity d on d.id=price.dataSourceId where i.isActive order by i.code,i.id limit 101
        """,
        Map.of("until", until));
  }

  default List<Map<String, Object>> findFilterExchanges() {
    return rows(
        "select s.exchange as exchange,count(*) as count " + UserReadOperations.SECURITY_JOIN
            + " where s.isActive and c.isActive group by s.exchange order by s.exchange",
        Map.of());
  }

  default List<Map<String, Object>> findFilterIndustries() {
    return rows(
        "select c.industryName as name,count(distinct c.id) as count " + UserReadOperations.SECURITY_JOIN
            + " where s.isActive and c.isActive and c.industryName is not null group by c.industryName order by c.industryName",
        Map.of());
  }

  default Map<String, Object> findIndex(String code) {
    return one(
        "select id as id,code as code,name as name,exchange as exchange,currency as currency,isActive as active from MarketIndexEntity where code=:code",
        Map.of("code", code),
        "Market index");
  }

  default UserReadSupport.Page<Map<String, Object>> queryIndices(int page, int size) {
    return page(
        "select i.id as id,i.code as code,i.name as name,i.exchange as exchange,i.currency as currency,i.isBenchmark as benchmark,i.isActive as active",
        "from MarketIndexEntity i where i.isActive",
        "order by i.code,i.id",
        Map.of(),
        page,
        size,
        100,
        "Stored index catalog; registration alone does not mean price history exists.");
  }

  default UserReadSupport.Page<Map<String, Object>> queryIndexPrices(
      UUID indexId, Instant start, Instant until, int page, int size) {
    return page(
        """
        select p.id as id,p.priceTimestamp as timestamp,cast(function('timezone','Asia/Ho_Chi_Minh',p.priceTimestamp) as LocalDate) as tradingDate,
        p.openValue as open,p.highValue as high,p.lowValue as low,p.closeValue as close,p.volume as volume,p.tradingValue as tradingValue,
        p.intervalCode as interval,'POINTS' as unit,d.code as sourceCode,p.dataVersionId as versionId
        """,
        "from IndexPriceEntity p join DataSourceEntity d on d.id=p.dataSourceId join DataVersionEntity v on v.id=p.dataVersionId and v.status='ACTIVATED' where p.marketIndexId=:id and p.isCanonical and p.intervalCode='1d' and p.priceTimestamp>=:start and p.priceTimestamp<:until",
        "order by p.priceTimestamp,p.id",
        Map.of("id", indexId, "start", start, "until", until),
        page,
        size,
        500,
        true,
        "Index values are points; stored daily bars only. Missing observations are not interpolated.");
  }

  default UserReadSupport.Page<Map<String, Object>> queryMembers(UUID indexId, LocalDate date, int page, int size) {
    return page(
        "select s.symbol as symbol,s.exchange as exchange,c.legalName as companyName,m.effectiveFrom as effectiveFrom,m.effectiveTo as effectiveTo,m.weight as weight",
        "from SecurityIndexMembershipEntity m join SecurityEntity s on s.id=m.securityId join CompanyEntity c on c.id=s.companyId where m.marketIndexId=:id and m.effectiveFrom<=:date and (m.effectiveTo is null or m.effectiveTo>:date)",
        "order by s.symbol,s.exchange,m.id",
        Map.of("id", indexId, "date", date),
        page,
        size,
        100,
        "Effective interval is [from,to). Stored membership dates do not certify historical index composition or point-in-time availability.");
  }

  default UserReadSupport.Page<Map<String, Object>> queryMacroSeries(int page, int size) {
    return page(
        "select m.id as id,m.code as code,m.name as name,m.countryCode as countryCode,m.frequency as frequency,m.unit as unit,m.description as description,d.code as sourceCode",
        "from MacroSeriesEntity m join DataSourceEntity d on d.id=m.dataSourceId where m.isActive",
        "order by m.code,d.code,m.id",
        Map.of(),
        page,
        size,
        100,
        "Use series UUID: a series code can exist at several providers.");
  }

  default void verifyMacroSeries(UUID id) {
    one("select id as id from MacroSeriesEntity where id=:id and isActive", Map.of("id", id), "Macro series");
  }

  default UserReadSupport.Page<Map<String, Object>> queryMacroObservations(
      UUID id, LocalDate start, LocalDate end, int page, int size) {
    return page(
        "select o.id as id,m.code as code,m.unit as unit,m.frequency as frequency,m.countryCode as countryCode,o.observationDate as date,o.value as value,o.valueText as valueText,o.updatedAt as storedAt,d.code as sourceCode,o.dataVersionId as versionId",
        "from MacroObservationEntity o join MacroSeriesEntity m on m.id=o.macroSeriesId join DataSourceEntity d on d.id=m.dataSourceId join DataVersionEntity v on v.id=o.dataVersionId and v.status='ACTIVATED' where o.macroSeriesId=:id and o.observationDate>=:start and o.observationDate<=:end",
        "order by o.observationDate,o.id",
        Map.of("id", id, "start", start, "end", end),
        page,
        size,
        500,
        "Observation dates are economic periods, not verified release/vintage dates. Null values remain missing.");
  }

  default UserReadSupport.Page<Map<String, Object>> queryForeign(
      UUID securityId, LocalDate from, LocalDate to, int page, int size) {
    return page(
        """
        select f.id as id,f.tradingDate as tradingDate,f.buyVolume as buyVolume,f.sellVolume as sellVolume,
        'SHARES' as volumeUnit,f.sourceObservedAt as sourceObservedAt,f.createdAt as storedAt,d.code as sourceCode,f.dataVersionId as versionId
        """,
        "from SecurityForeignObservationEntity f join DataSourceEntity d on d.id=f.dataSourceId join DataVersionEntity v on v.id=f.dataVersionId and v.status='ACTIVATED' where f.securityId=:security and f.isCanonical and f.tradingDate between :from and :to",
        "order by f.tradingDate,f.id",
        Map.of("security", securityId, "from", from, "to", to),
        page,
        size,
        100,
        "Activated canonical source observations only. Source volume contract is SHARES. Missing buy/sell volume stays null; absence of a day does not mean zero.");
  }

  default UserReadSupport.Page<Map<String, Object>> queryReference(
      UUID securityId, Instant start, Instant until, int page, int size) {
    return page(
        """
        select r.id as id,r.observedAt as observedAt,r.sourceEffectiveAt as sourceEffectiveAt,r.industryName as industryName,
        r.outstandingShares as outstandingShares,r.currentVenueListingDate as currentVenueListingDate,r.delistedDate as delistedDate,
        r.listingStatus as listingStatus,d.code as sourceCode,r.dataVersionId as versionId
        """,
        "from SecurityReferenceObservationEntity r join DataSourceEntity d on d.id=r.dataSourceId join DataVersionEntity v on v.id=r.dataVersionId and v.status='ACTIVATED' where r.securityId=:security and r.observedAt>=:start and r.observedAt<:until",
        "order by r.observedAt desc,r.id",
        Map.of("security", securityId, "start", start, "until", until),
        page,
        size,
        100,
        "Observed reference snapshots, not reconstructed historical master data. Filter uses observedAt in Asia/Ho_Chi_Minh. Current venue listing date is not necessarily the original listing date.");
  }

  default Map<String, Object> findPriceLineage(long id, UUID securityId) {
    return one(
        "select " + PRICE_FIELDS + """
        ,v.status as versionStatus,v.activatedAt as activatedAt,r.fetchedAt as sourceFetchedAt,r.sourceUrl as sourceUrl
        """ + PRICES + """
        left join RawPayloadEntity r on r.id=p.rawPayloadId
        where p.id=:id and p.securityId=:security and p.isCanonical and p.intervalCode in ('1d','snapshot')
        """,
        Map.of("id", id, "security", securityId),
        "Published price");
  }
}
