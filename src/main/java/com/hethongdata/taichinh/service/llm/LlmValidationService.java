package com.hethongdata.taichinh.service.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.hethongdata.taichinh.entity.validation.ValidationResultEntity;
import com.hethongdata.taichinh.repository.jpa.validation.ValidationResultJpaRepository;
import com.hethongdata.taichinh.repository.jpa.validation.ValidationRuleJpaRepository;
import com.hethongdata.taichinh.service.ingestion.ChecksumService;
import org.springframework.stereotype.Service;
import java.util.*;

/** Shared DB rule catalogue and per-rule audit, executed inside the result publication transaction. */
@Service
public class LlmValidationService {
    public record Evaluation(UUID round,List<String> errors,boolean technicalFailure,boolean warnings) {}
    private static final Set<String> COMMON=Set.of("LLM_RESPONSE_READY","LLM_RESPONSE_SCHEMA","LLM_SOURCE_ID",
            "LLM_EVIDENCE_QUOTES","LLM_COMPANY_REFERENCES","LLM_ANALYSIS_COMPLETENESS",
            "LLM_COMPANY_IMPACT_UNIQUE","LLM_SOURCE_SNAPSHOT","LLM_PROMPT_SNAPSHOT");
    private final ValidationRuleJpaRepository repository;
    private final ValidationResultJpaRepository results;
    private final LlmJson json;
    private final ChecksumService hashes;
    public LlmValidationService(ValidationRuleJpaRepository repository, ValidationResultJpaRepository results,LlmJson json,ChecksumService hashes) {
        this.repository=repository;this.results=results;this.json=json;this.hashes=hashes;
    }
    private List<JsonNode> rules(String task) {
        return repository.findLlmOutputRulesJson().stream().map(json::read).filter(r->{
                var tasks=r.path("config").path("tasks");
                if(!tasks.isArray()||!r.path("config").hasNonNull("version"))
                    throw new IllegalStateException("INVALID_LLM_RULE_CONFIG: "+r.path("code").asText());
                for(var t:tasks) if(task.equals(t.asText())) return true;
                return false;
            }).toList();
    }
    private void ensureComplete(List<JsonNode> rules,String task) {
        var required=new HashSet<>(COMMON);if("NEWS_FINANCIAL_FACTS".equals(task)) required.add("LLM_FINANCIAL_FACTS");
        for(var rule:rules) {
            String executor=rule.path("executor").asText();
            if(!COMMON.contains(executor)&&!"LLM_FINANCIAL_FACTS".equals(executor))
                throw new IllegalStateException("UNKNOWN_LLM_EXECUTOR: "+executor);
            if(!Set.of("ERROR","CRITICAL","WARNING").contains(rule.path("severity").asText()))
                throw new IllegalStateException("INVALID_LLM_RULE_SEVERITY");
            if(rule.path("code").asText().equals(executor)&&!"WARNING".equals(rule.path("severity").asText())) required.remove(executor);
        }
        if(!required.isEmpty()) throw new IllegalStateException("MISSING_BLOCKING_LLM_RULES: "+new TreeSet<>(required));
    }
    public String fingerprint(String task) {
        var rules=rules(task);ensureComplete(rules,task);return fingerprint(rules);
    }
    private String fingerprint(List<JsonNode> rules) {return hashes.sha256(json.mapper().valueToTree(rules).toString());}
    public Evaluation evaluate(UUID run,LlmPromptCatalog.Template template,NewsLlmContext.Context context,
            JsonNode output,List<String> readiness,boolean sourceCurrent,boolean promptCurrent,String expectedPolicy) {
        UUID round=UUID.randomUUID();var errors=new ArrayList<String>();boolean technical=false,warnings=false;
        List<JsonNode> rules;
        try {rules=rules(template.task());} catch(Exception e) {return new Evaluation(round,List.of(e.getMessage()),true,false);}
        try {ensureComplete(rules,template.task());} catch(Exception e) {errors.add(e.getMessage());technical=true;}
        boolean policyCurrent=fingerprint(rules).equals(expectedPolicy);
        boolean ready=readiness.isEmpty()&&output!=null;
        boolean schemaOk=false;
        try {schemaOk=ready&&LlmJson.validateSchema(template.responseSchema(),output).isEmpty();}
        catch(Exception e) {errors.add("LLM_SCHEMA_EXECUTOR_ERROR");technical=true;}
        for(var rule:rules) {
            String executor=rule.path("executor").asText(),state="PASS",message="Rule passed";
            List<String> issues=List.of();
            try {
                switch(executor) {
                    case "LLM_RESPONSE_READY" -> issues=ready?List.of():readiness.isEmpty()?List.of("RESPONSE_MISSING"):readiness;
                    case "LLM_SOURCE_SNAPSHOT" -> issues=sourceCurrent?List.of():List.of("SOURCE_CHANGED_DURING_RUN");
                    case "LLM_PROMPT_SNAPSHOT" -> {
                        var problems=new ArrayList<String>();
                        if(!promptCurrent) problems.add("TEMPLATE_CHANGED_DURING_RUN");
                        if(!policyCurrent) problems.add("VALIDATION_RULES_CHANGED_DURING_RUN");
                        issues=problems;
                    }
                    default -> {
                        if(!ready||(!schemaOk&&!"LLM_RESPONSE_SCHEMA".equals(executor))) {
                            state="SKIP";message="Prerequisite response/schema failed; publication remains blocked";
                        } else issues=executeNewsRule(executor,template,context.input(),output);
                    }
                }
            } catch(Exception e) {issues=List.of("LLM_RULE_EXECUTOR_ERROR: "+executor);technical=true;}
            if(!issues.isEmpty()) {
                state="FAIL";message=String.join("; ",issues);
                if("WARNING".equals(rule.path("severity").asText())) warnings=true;else errors.addAll(issues);
            }
            results.save(ValidationResultEntity.forLlmOutput(rule.path("id").asLong(),rule.path("code").asText(),rule.path("severity").asText(),
                    run, round, state, rule,
                    json.mapper().valueToTree(issues).toString(),message));
        }
        return new Evaluation(round,List.copyOf(new LinkedHashSet<>(errors)),technical,warnings);
    }

    // ---- NEWS response rules (executors referenced by validation_rules.executor_key) ----
    public static List<String> newsResponseErrors(LlmPromptCatalog.Template template,JsonNode input,JsonNode output) {
        var errors=new ArrayList<>(LlmJson.validateSchema(template.responseSchema(),output));
        if(!errors.isEmpty()) return errors;
        JsonNode article=input.path("article");
        if(!article.path("id").asText().equals(output.path("source_article_id").asText())) errors.add("SOURCE_ARTICLE_MISMATCH");
        Map<String,String> segments=new HashMap<>();
        article.path("segments").forEach(s->segments.put(s.path("id").asText(),s.path("text").asText()));
        Set<String> companies=new HashSet<>();
        article.path("companies").forEach(c->companies.add(c.path("company_id").asText()));
        inspect(output,segments,companies,errors);
        String status=output.path("status").asText();
        if("INSUFFICIENT".equals(status)) errors.add("INSUFFICIENT_CONTENT");
        if(("PARTIAL".equals(status)||"NOT_APPLICABLE".equals(status)) && output.path("limitations").isEmpty())
            errors.add("LIMITATIONS_REQUIRED");
        if(!"NEWS_FINANCIAL_FACTS".equals(template.task()) && output.path("sections").isEmpty()) errors.add("SECTIONS_REQUIRED");
        if("NEWS_FINANCIAL_FACTS".equals(template.task())) {
            if("NOT_APPLICABLE".equals(status) != output.path("facts").isEmpty()) errors.add("FACTS_STATUS_MISMATCH");
            output.path("facts").forEach(f->{
                StringBuilder quoted=new StringBuilder();
                f.path("evidence").forEach(e->quoted.append(e.path("quote").asText()).append('\n'));
                if(!quoted.toString().contains(f.path("value_text").asText())) errors.add("FINANCIAL_VALUE_NOT_IN_EVIDENCE");
                for(String key:List.of("unit","period","attributed_to"))
                    if(!f.path(key).isNull() && !quoted.toString().contains(f.path(key).asText())) errors.add(key.toUpperCase()+"_NOT_IN_EVIDENCE");
            });
        }
        if(statesNumberOutsideArticle(article,output)) errors.add("NUMBER_NOT_IN_ARTICLE");
        Set<String> impactCompanies=new HashSet<>();
        output.path("company_impacts").forEach(i->{ if(!impactCompanies.add(i.path("company_id").asText())) errors.add("DUPLICATE_COMPANY_IMPACT"); });
        return List.copyOf(errors);
    }
    private static final java.util.regex.Pattern NUMBER=java.util.regex.Pattern.compile("(?<![\\p{L}\\d])\\d+(?:[.,]\\d+)*");
    private static final java.util.regex.Pattern UNIT=java.util.regex.Pattern.compile("\\s*(?:%|(?:phần trăm|tỷ|tỉ|triệu|nghìn|đồng|usd|vnd)\\b)",
            java.util.regex.Pattern.CASE_INSENSITIVE|java.util.regex.Pattern.UNICODE_CASE|java.util.regex.Pattern.UNICODE_CHARACTER_CLASS);
    /** Narrative text may only state numbers the article itself states; separators are ignored. */
    private static boolean statesNumberOutsideArticle(JsonNode article,JsonNode output) {
        Set<String> known=new HashSet<>();
        var source=new StringBuilder(article.path("title").asText()).append('\n').append(article.path("sapo").asText())
                .append('\n').append(article.path("published_at").asText());
        article.path("segments").forEach(s->source.append('\n').append(s.path("text").asText()));
        NUMBER.matcher(source).results().forEach(m->known.addAll(numberForms(m.group())));
        var narrative=new StringBuilder(output.path("overview").asText());
        output.path("sections").forEach(s->narrative.append('\n').append(s.path("heading").asText()).append('\n').append(s.path("content").asText()));
        output.path("company_impacts").forEach(i->narrative.append('\n').append(i.path("rationale").asText()));
        // A bare single digit is usually an ordinal or count ("quý 3"); with a unit it is a figure.
        return NUMBER.matcher(narrative).results()
                .filter(n->n.group().length()>1||UNIT.matcher(narrative).region(n.end(),narrative.length()).lookingAt())
                .anyMatch(n->Collections.disjoint(known,numberForms(n.group())));
    }
    /** 1.250 may be a grouped 1250 or a decimal 1.25, so both readings count as the same number. */
    private static Set<String> numberForms(String text) {
        var forms=new HashSet<String>();
        forms.add(new java.math.BigDecimal(text.replaceAll("[.,]","")).toPlainString());
        int last=Math.max(text.lastIndexOf('.'),text.lastIndexOf(','));
        if(last>0) forms.add(new java.math.BigDecimal(text.substring(0,last).replaceAll("[.,]","")+"."+text.substring(last+1))
                .stripTrailingZeros().toPlainString());
        return forms;
    }
    static List<String> executeNewsRule(String executor,LlmPromptCatalog.Template template,JsonNode input,JsonNode output) {
        if("LLM_RESPONSE_SCHEMA".equals(executor)) return LlmJson.validateSchema(template.responseSchema(),output);
        var all=newsResponseErrors(template,input,output);
        Set<String> names=switch(executor) {
            case "LLM_SOURCE_ID" -> Set.of("SOURCE_ARTICLE_MISMATCH");
            case "LLM_EVIDENCE_QUOTES" -> Set.of("EVIDENCE_QUOTE_MISMATCH","NUMBER_NOT_IN_ARTICLE");
            case "LLM_COMPANY_REFERENCES" -> Set.of("UNKNOWN_COMPANY");
            case "LLM_ANALYSIS_COMPLETENESS" -> Set.of("INSUFFICIENT_CONTENT","LIMITATIONS_REQUIRED","SECTIONS_REQUIRED");
            case "LLM_FINANCIAL_FACTS" -> Set.of("FACTS_STATUS_MISMATCH","FINANCIAL_VALUE_NOT_IN_EVIDENCE",
                    "UNIT_NOT_IN_EVIDENCE","PERIOD_NOT_IN_EVIDENCE","ATTRIBUTED_TO_NOT_IN_EVIDENCE");
            case "LLM_COMPANY_IMPACT_UNIQUE" -> Set.of("DUPLICATE_COMPANY_IMPACT");
            default -> throw new IllegalArgumentException("Unknown LLM executor: "+executor);
        };
        return all.stream().filter(names::contains).distinct().toList();
    }
    private static void inspect(JsonNode node,Map<String,String> segments,Set<String> companies,List<String> errors) {
        if(node.isObject()) {
            if(node.has("segment_id")) {
                String body=segments.get(node.path("segment_id").asText());
                if(body==null || !body.contains(node.path("quote").asText())) errors.add("EVIDENCE_QUOTE_MISMATCH");
            }
            if(node.hasNonNull("company_id") && !companies.contains(node.path("company_id").asText())) errors.add("UNKNOWN_COMPANY");
        }
        node.forEach(child->{ if(child.isContainerNode()) inspect(child,segments,companies,errors); });
    }
}
