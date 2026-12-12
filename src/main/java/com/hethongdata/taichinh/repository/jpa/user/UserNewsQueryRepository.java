package com.hethongdata.taichinh.repository.jpa.user;

import com.hethongdata.taichinh.entity.NewsArticleEntity;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserNewsQueryRepository extends JpaRepository<NewsArticleEntity, UUID> {

    @Query(value = """
        SELECT n.id as id, n.title as title, n.sapo as sapo,
            case when lower(n.canonicalUrl) like 'https://%' or lower(n.canonicalUrl) like 'http://%' then n.canonicalUrl end as url,
            n.author as author, n.language as language, n.publishedAt as publishedAt,
            n.crawledAt as crawledAt, d.code as sourceCode, d.name as sourceName, (n.contentText is not null
              AND length(trim(n.contentText))>0) as hasContent
        FROM NewsArticleEntity n
        JOIN DataSourceEntity d on d.id = n.dataSourceId
        WHERE n.duplicateOfNewsArticleId is null
          AND n.dedupStatus = 'UNIQUE'
          AND not n.isDeletedSource
          AND coalesce(function('jsonb_extract_path_text', n.metadata, 'is_test'), 'false')<>'true'
          AND exists(select 1
            FROM RawPayloadEntity r
            JOIN DataVersionEntity v on v.ingestionRunId = r.ingestionRun.id
              AND v.status = 'ACTIVATED'
            WHERE r.id = n.rawPayloadId)
          AND (n.title ilike :search or n.sapo ilike :search)
          AND (cast(:security as String) is null or exists(select 1
                FROM NewsArticleCompanyEntity x
                WHERE x.newsArticleId = n.id
                  AND (x.securityId = :security or (x.securityId is null
                          AND x.companyId = :company))))
          AND (cast(:start as String) is null or n.publishedAt >= :start)
          AND (cast(:until as String) is null or n.publishedAt < :until)
        ORDER BY n.publishedAt desc nulls last, n.crawledAt desc, n.id
        """, countQuery = """
        SELECT count(*)
        FROM NewsArticleEntity n
        JOIN DataSourceEntity d on d.id = n.dataSourceId
        WHERE n.duplicateOfNewsArticleId is null
          AND n.dedupStatus = 'UNIQUE'
          AND not n.isDeletedSource
          AND coalesce(function('jsonb_extract_path_text', n.metadata, 'is_test'), 'false')<>'true'
          AND exists(select 1
            FROM RawPayloadEntity r
            JOIN DataVersionEntity v on v.ingestionRunId = r.ingestionRun.id
              AND v.status = 'ACTIVATED'
            WHERE r.id = n.rawPayloadId)
          AND (n.title ilike :search or n.sapo ilike :search)
          AND (cast(:security as String) is null or exists(select 1
                FROM NewsArticleCompanyEntity x
                WHERE x.newsArticleId = n.id
                  AND (x.securityId = :security or (x.securityId is null
                          AND x.companyId = :company))))
          AND (cast(:start as String) is null or n.publishedAt >= :start)
          AND (cast(:until as String) is null or n.publishedAt < :until)
        """)
    Page<Map<String, Object>> queryNews(
            @Param("search") String search,
            @Param("security") UUID securityId,
            @Param("company") UUID companyId,
            @Param("start") Instant start,
            @Param("until") Instant until,
            Pageable pageable);

    @Query(value = """
        SELECT n.id as id, n.title as title, n.sapo as sapo,
            case when lower(n.canonicalUrl) like 'https://%' or lower(n.canonicalUrl) like 'http://%' then n.canonicalUrl end as url,
            n.author as author, n.language as language, n.publishedAt as publishedAt,
            n.crawledAt as crawledAt, d.code as sourceCode, d.name as sourceName, (n.contentText is not null
              AND length(trim(n.contentText))>0) as hasContent
        FROM NewsArticleEntity n
        JOIN DataSourceEntity d on d.id = n.dataSourceId
        WHERE n.duplicateOfNewsArticleId is null
          AND n.dedupStatus = 'UNIQUE'
          AND not n.isDeletedSource
          AND coalesce(function('jsonb_extract_path_text', n.metadata, 'is_test'), 'false')<>'true'
          AND exists(select 1
            FROM RawPayloadEntity r
            JOIN DataVersionEntity v on v.ingestionRunId = r.ingestionRun.id
              AND v.status = 'ACTIVATED'
            WHERE r.id = n.rawPayloadId)
          AND n.id = :id
        """)
    Map<String, Object> findVisibleArticle(
            @Param("id") UUID id);

    @Query(value = """
        SELECT substring(contentText, 1, 100000) as contentText, coalesce(length(contentText)>100000,
            false) as contentTruncated
        FROM NewsArticleEntity
        WHERE id = :id
        """)
    Map<String, Object> findArticleContent(
            @Param("id") UUID id);

    @Query(value = """
        SELECT c.id as companyId, c.legalName as companyName, s.symbol as symbol, s.exchange as exchange,
            x.matchMethod as matchMethod,
        case when lower(cast(function('jsonb_extract_path_text', x.matchEvidence,
            'kind') as String)) = 'source_job' then 'SOURCE_JOB' else x.matchMethod end as associationType
        FROM NewsArticleCompanyEntity x
        JOIN CompanyEntity c on c.id = x.companyId
        LEFT JOIN SecurityEntity s on s.id = x.securityId
        WHERE x.newsArticleId = :id
        ORDER BY c.legalName, s.symbol, s.exchange, x.id limit 101
        """)
    List<Map<String, Object>> findArticleCompanies(
            @Param("id") UUID id);
}
