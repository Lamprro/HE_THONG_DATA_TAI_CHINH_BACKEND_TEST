package com.hethongdata.taichinh.repository.jpa.validation;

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
}
