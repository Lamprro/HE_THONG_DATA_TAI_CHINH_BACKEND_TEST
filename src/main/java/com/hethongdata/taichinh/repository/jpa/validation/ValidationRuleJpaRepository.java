package com.hethongdata.taichinh.repository.jpa.validation;

import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Page;
import com.hethongdata.taichinh.entity.validation.ValidationRuleEntity;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ValidationRuleJpaRepository extends JpaRepository<ValidationRuleEntity, Long> {
    Optional<ValidationRuleEntity> findByCode(String code);

    List<ValidationRuleEntity> findByIsActiveTrueOrderByIdAsc();

    @Query(value = """
        SELECT jsonb_build_object('id',id,'code',code,'executor',executor_key,'severity',severity,
            'config',rule_config,'domain',data_domain)::text
        FROM validation_rules WHERE data_domain='LLM_OUTPUT' AND is_active ORDER BY code
        """, nativeQuery = true)
    List<String> findLlmOutputRulesJson();

    @Query(value = """
        SELECT jsonb_build_object('id',id,'code',code,'executor',executor_key,'severity',severity,'config',rule_config)::text
        FROM validation_rules WHERE data_domain='LLM_FORECAST' AND is_active ORDER BY code
        """, nativeQuery = true)
    List<String> findLlmForecastRulesJson();

    String RULE_HISTORY_FILTER = """
            where (cast(:active as boolean) is null or t.is_active = :active) and
              (:dataDomain = '' or t.data_domain = :dataDomain) and
              (:severity = '' or t.severity = :severity) and
              (:search = '' or strpos(lower(concat_ws(' ', t.id, t.code, t.name, t.description, t.executor_key, t.data_domain, t.rule_type)), lower(:search)) > 0)
            """;

    @Query(value = """
            select t.*
            from validation_rules t
            """ + RULE_HISTORY_FILTER + " order by t.created_at desc nulls last, t.id desc",
            countQuery = "select count(*) from validation_rules t " + RULE_HISTORY_FILTER, nativeQuery = true)
    Page<ValidationRuleEntity> findRuleHistory(
            @Param("active") Boolean active, @Param("dataDomain") String dataDomain,
            @Param("severity") String severity, @Param("search") String search,
            Pageable pageable);
}
