package com.hethongdata.taichinh.repository.jpa.user;

import com.hethongdata.taichinh.entity.master.SecurityEntity;
import com.hethongdata.taichinh.service.user.UserReadSupport;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserSecurityQueryRepository extends JpaRepository<SecurityEntity, UUID>, UserReadOperations {
  default UserReadSupport.Page<Map<String, Object>> querySecurities(
      String search, String exchange, boolean activeOnly, int page, int size) {
    var args = new HashMap<String, Object>();
    args.put("search", UserReadSupport.search(search));
    args.put("activeOnly", activeOnly);
    String where = UserReadOperations.SECURITY_JOIN
        + "where (:activeOnly=false or (s.isActive and c.isActive)) and (s.symbol ilike :search or c.legalName ilike :search or c.shortName ilike :search)";
    if (exchange != null && !exchange.isBlank()) {
      args.put("exchange", UserReadSupport.code(exchange));
      where += " and s.exchange=:exchange";
    }
    return page(
        "select " + UserReadOperations.SECURITY_FIELDS, where, "order by s.symbol,s.exchange,s.id",
        args, page, size, 100, "Stored master data; listing and shares may be incomplete or historical.");
  }

  default Map<String, Object> findCompanyRow(UUID id) {
    return one(
        """
        select id as id,companyCode as companyCode,legalName as legalName,shortName as shortName,
        englishName as englishName,industryCode as industryCode,industryName as industryName,sectorName as sectorName,
        website as website,headquarters as headquarters,foundedDate as foundedDate,listingStatus as listingStatus,description as description,isActive as active,updatedAt as updatedAt
        from CompanyEntity where id=:id
        """,
        Map.of("id", id), "Company");
  }

  default List<Map<String, Object>> findCompanySecurities(UUID companyId) {
    return rows(
        "select " + UserReadOperations.SECURITY_FIELDS + UserReadOperations.SECURITY_JOIN + "where c.id=:id order by s.symbol,s.exchange,s.id",
        Map.of("id", companyId));
  }

  default UserReadSupport.Page<Map<String, Object>> queryCompanies(
      String search, boolean activeOnly, int page, int size) {
    return page(
        "select c.id as id,c.companyCode as companyCode,c.legalName as legalName,c.shortName as shortName,c.industryName as industryName,c.sectorName as sectorName,c.isActive as active",
        "from CompanyEntity c where (:activeOnly=false or c.isActive) and (c.legalName ilike :search or c.shortName ilike :search or c.companyCode ilike :search)",
        "order by c.legalName,c.id", Map.of("search", UserReadSupport.search(search), "activeOnly", activeOnly), page, size, 100,
        "Company UUIDs are distinct from security UUIDs. One company can have multiple listings.");
  }

  default Map<String, Object> findPriceCoverage(Map<String, Object> args) {
    return one(
        """
        select count(*) as count,min(p.priceTimestamp) as firstTimestamp,max(p.priceTimestamp) as lastTimestamp,max(p.updatedAt) as lastStoredAt
        from MarketPriceEntity p join DataVersionEntity v on v.id=p.dataVersionId and v.status='ACTIVATED'
        where p.securityId=:security and p.isCanonical and p.intervalCode='1d'
        """,
        args, "Price coverage");
  }

  default Map<String, Object> findReportCoverage(Map<String, Object> args) {
    return one(
        """
        select count(*) as count,min(p.endDate) as firstPeriodEnd,max(p.endDate) as lastPeriodEnd,
        count(*) filter(where f.publishedAt is null) as missingPublishedAt,
        count(*) filter(where f.reportScope is null or f.reportScope='UNKNOWN') as unknownScope,
        count(*) filter(where f.periodBasis is null or f.periodBasis='UNKNOWN') as unknownPeriodBasis,max(f.createdAt) as lastStoredAt
        """ + UserFinancialQueryRepository.STATEMENTS,
        args, "Report coverage");
  }

  default Map<String, Object> findMetricCoverage(Map<String, Object> args) {
    return one(
        """
        select count(*) as count,min(m.asOfDate) as firstAsOfDate,max(m.asOfDate) as lastAsOfDate,max(m.createdAt) as lastStoredAt
        from FinancialMetricEntity m where m.companyId=:company and m.isCanonical and m.qualityStatus in ('VALID','WARNING')
        and ((m.dataVersionId is null and m.isDerived) or exists(select 1 from DataVersionEntity v where v.id=m.dataVersionId and v.status='ACTIVATED'))
        """,
        args, "Metric coverage");
  }

  default Map<String, Object> findNewsCoverage(Map<String, Object> args) {
    return one(
        "select count(*) as count,max(n.publishedAt) as lastPublishedAt,max(n.crawledAt) as lastCrawledAt "
            + UserNewsQueryRepository.VISIBLE
            + " and exists(select 1 from NewsArticleCompanyEntity x where x.newsArticleId=n.id and (x.securityId=:security or (x.securityId is null and x.companyId=:company)))",
        args, "News coverage");
  }
}
