package com.hethongdata.taichinh.service.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hethongdata.taichinh.repository.jpa.news.NewsLlmQueryRepository;
import com.hethongdata.taichinh.service.ingestion.ChecksumService;
import org.springframework.stereotype.Service;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Service
public class NewsLlmContext {
    public record Context(JsonNode input, String sourceHash, List<String> issues) {
        public boolean eligible() { return issues.isEmpty(); }
    }
    private final NewsLlmQueryRepository newsRepo;
    private final LlmJson json;
    private final ChecksumService hashes;
    public NewsLlmContext(NewsLlmQueryRepository newsRepo,LlmJson json,ChecksumService hashes) {
        this.newsRepo=newsRepo;
        this.json=json;
        this.hashes=hashes;
    }
    public Context build(UUID id,String task) {
        var row = newsRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("News article not found: " + id));
        var issues=new java.util.ArrayList<String>();
        String content=row.getContentText(), title=row.getTitle();
        String url=row.getCanonicalUrl(), hash=row.getContentHash();
        JsonNode metadata=row.getMetadata();
        if(content==null || content.strip().length()<200) issues.add("BODY_MISSING_OR_TOO_SHORT");
        if(content!=null && content.length()>150000) issues.add("BODY_EXCEEDS_CONTEXT_LIMIT");
        if(title==null || title.isBlank()) issues.add("TITLE_MISSING");
        if(row.getPublishedAt()==null) issues.add("PUBLISHED_AT_MISSING");
        if(!"UNIQUE".equals(row.getDedupStatus()) || row.getDuplicateOfNewsArticleId()!=null) issues.add("DUPLICATE_OR_UNRESOLVED");
        if(Boolean.TRUE.equals(row.getIsDeletedSource())) issues.add("DELETED_SOURCE");
        if(metadata.path("llm_excluded").asBoolean() || metadata.path("is_test").asBoolean()
                || (url!=null && url.matches("(?i).*(real-db-|localhost|example\\.com|/test/).*"))) issues.add("TEST_OR_EXCLUDED_SOURCE");
        if(content!=null && content.contains("Giá hiện tại Thay đổi Xem hồ sơ doanh nghiệp TIN MỚI")) issues.add("PAGE_CHROME_IN_BODY");
        if(content!=null && !hashes.sha256(content).equals(hash)) issues.add("CONTENT_HASH_MISMATCH");
        ObjectNode article=json.mapper().createObjectNode();
        article.put("id",id.toString()).put("title",title==null?"":title).put("sapo",row.getSapo());
        if(article.path("sapo").isNull()) article.put("sapo","");
        String published = row.getPublishedAt() == null ? ""
                : row.getPublishedAt().atOffset(ZoneOffset.ofHours(7)).toString();
        article.put("published_at",published).put("url",url==null?"":url).put("content_hash",hash==null?"":hash);
        var segments=article.putArray("segments");
        // Preserve exact contiguous text for quote validation; no silent truncation.
        if(content!=null) {int index=1;for(String text:segmentText(content))
            segments.addObject().put("id","p"+index++).put("text",text);}
        var companies=article.putArray("companies");
        for (var match : newsRepo.findContextCompanies(id)) {
            var company = companies.addObject();
            company.put("company_id", match.getCompanyId().toString());
            company.put("security_id", match.getSecurityId() == null ? null : match.getSecurityId().toString());
            company.put("name", match.getName()).put("symbol", match.getSymbol());
            company.put("match_method", match.getMatchMethod());
            company.set("match_evidence", match.getMatchEvidence() == null
                    ? json.mapper().nullNode() : json.read(match.getMatchEvidence()));
        }
        ObjectNode input=json.mapper().createObjectNode();
        input.put("schema_version","news.input.v1").put("task_code",task).set("article",article);
        return new Context(input,hashes.sha256(article.toString()),List.copyOf(issues));
    }
    static List<String> segmentText(String content) {
        var result=new java.util.ArrayList<String>();
        var sentences=java.text.BreakIterator.getSentenceInstance(java.util.Locale.forLanguageTag("vi"));
        sentences.setText(content);
        for(int start=0;start<content.length();) {
            int end=Math.min(start+1800,content.length());
            if(end<content.length()) {
                int boundary=sentences.preceding(end+1);
                if(boundary>start) end=boundary;
                else {int space=content.lastIndexOf(' ',end);if(space>start) end=space;}
                if(Character.isHighSurrogate(content.charAt(end-1))) end--;
            }
            result.add(content.substring(start,end));start=end;
        }
        return List.copyOf(result);
    }
}
