package com.hethongdata.taichinh.repository.jpa.user;

import com.hethongdata.taichinh.entity.NewsArticleEntity;
import com.hethongdata.taichinh.service.user.UserReadSupport;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserNewsQueryRepository extends JpaRepository<NewsArticleEntity, UUID>, UserReadOperations {
  String VISIBLE = """
    from NewsArticleEntity n join DataSourceEntity d on d.id=n.dataSourceId
    where n.duplicateOfNewsArticleId is null and n.dedupStatus='UNIQUE' and not n.isDeletedSource
    and coalesce(function('jsonb_extract_path_text', n.metadata, 'is_test'),'false')<>'true'
    and exists(select 1 from RawPayloadEntity r join DataVersionEntity v on v.ingestionRunId=r.ingestionRun.id and v.status='ACTIVATED' where r.id=n.rawPayloadId)
    """;

  String FIELDS = """
    n.id as id,n.title as title,n.sapo as sapo,case when lower(n.canonicalUrl) like 'https://%' or lower(n.canonicalUrl) like 'http://%' then n.canonicalUrl end as url,n.author as author,n.language as language,
    n.publishedAt as publishedAt,n.crawledAt as crawledAt,d.code as sourceCode,d.name as sourceName,
    (n.contentText is not null and length(trim(n.contentText))>0) as hasContent
    """;

  default UserReadSupport.Page<Map<String, Object>> queryNews(
      String symbol, String exchange, String search, LocalDate from, LocalDate to, int page, int size) {
    var args = new HashMap<String, Object>();
    String where = VISIBLE;
    args.put("search", UserReadSupport.search(search));
    where += " and (n.title ilike :search or n.sapo ilike :search)";
    if (symbol != null && !symbol.isBlank()) {
      var security = resolve(symbol, exchange);
      args.put("security", UUID.fromString(security.get("id").toString()));
      args.put("company", UUID.fromString(security.get("companyId").toString()));
      where += " and exists(select 1 from NewsArticleCompanyEntity x where x.newsArticleId=n.id and (x.securityId=:security or (x.securityId is null and x.companyId=:company)))";
    } else if (exchange != null && !exchange.isBlank()) {
      throw new IllegalArgumentException("exchange requires a symbol for news filtering");
    }
    if (from != null || to != null) {
      var range = UserReadSupport.window(from, to, 1, 30);
      args.put("start", range.start());
      args.put("until", range.until());
      where += " and n.publishedAt>=:start and n.publishedAt<:until";
    }
    return page(
        "select " + FIELDS, where, "order by n.publishedAt desc nulls last,n.crawledAt desc,n.id",
        args, page, size, 100,
        "Only unique non-deleted stored articles from activated source batches. Date filters use publishedAt; unknown publication dates are excluded only when a date filter is used.",
        "A URL-only article remains readable as a link. publishedAt and crawledAt are different; missing body is not reconstructed.");
  }

  default Map<String, Object> findVisibleArticle(UUID id) {
    return one("select " + FIELDS + VISIBLE + " and n.id=:id", Map.of("id", id), "Published news article");
  }

  default Map<String, Object> findArticleContent(UUID id) {
    return one(
        "select substring(contentText,1,100000) as contentText,coalesce(length(contentText)>100000,false) as contentTruncated from NewsArticleEntity where id=:id",
        Map.of("id", id), "Article");
  }

  default List<Map<String, Object>> findArticleCompanies(UUID id) {
    return rows(
        """
        select c.id as companyId,c.legalName as companyName,s.symbol as symbol,s.exchange as exchange,x.matchMethod as matchMethod,
        case when lower(cast(function('jsonb_extract_path_text', x.matchEvidence, 'kind') as String))='source_job' then 'SOURCE_JOB' else x.matchMethod end as associationType
        from NewsArticleCompanyEntity x join CompanyEntity c on c.id=x.companyId left join SecurityEntity s on s.id=x.securityId
        where x.newsArticleId=:id order by c.legalName,s.symbol,s.exchange,x.id limit 101
        """,
        Map.of("id", id));
  }
}
