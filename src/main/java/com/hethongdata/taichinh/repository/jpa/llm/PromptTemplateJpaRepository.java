package com.hethongdata.taichinh.repository.jpa.llm;

import com.hethongdata.taichinh.entity.llm.PromptTemplateEntity;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface PromptTemplateJpaRepository extends JpaRepository<PromptTemplateEntity, UUID> {

    @Query(value = """
            SELECT id, task_code, version, input_domain, description, checksum, enabled, created_at
            FROM llm_prompt_templates ORDER BY task_code, created_at DESC, id
            """, nativeQuery = true)
    List<Map<String, Object>> findAllSummary();

    @Query(value = """
            SELECT cast(to_jsonb(p) AS text) FROM llm_prompt_templates p WHERE id = :id
            """, nativeQuery = true)
    Optional<String> findJsonById(UUID id);

    @Modifying
    @Query(value = """
            INSERT INTO llm_prompt_templates(id, task_code, version, input_domain, description, system_prompt,
                request_schema, response_schema, checksum, enabled)
            VALUES (:id, :task, :version, :inputDomain, :description, :systemPrompt,
                cast(:requestSchema AS jsonb), cast(:responseSchema AS jsonb), :checksum, false)
            ON CONFLICT (task_code, version) DO NOTHING
            """, nativeQuery = true)
    int insertVersion(UUID id, String task, String version, String inputDomain, String description,
            String systemPrompt, String requestSchema, String responseSchema, String checksum);

    @Modifying
    @Query(value = """
            INSERT INTO llm_prompt_templates(id, task_code, version, input_domain, description, system_prompt,
                request_schema, response_schema, checksum, enabled)
            VALUES (:id, :task, :version, :inputDomain, :description, :systemPrompt,
                cast(:requestSchema AS jsonb), cast(:responseSchema AS jsonb), :checksum, true)
            """, nativeQuery = true)
    int insertActiveVersion(UUID id, String task, String version, String inputDomain, String description,
            String systemPrompt, String requestSchema, String responseSchema, String checksum);

    @Modifying
    @Query("UPDATE PromptTemplateEntity p SET p.enabled = false WHERE p.taskCode = :task AND p.enabled")
    void disableTaskPrompts(String task);

    @Modifying
    @Query("UPDATE PromptTemplateEntity p SET p.enabled = false WHERE p.taskCode = :task")
    void disableAllTaskPrompts(String task);

    @Modifying
    @Query("UPDATE PromptTemplateEntity p SET p.enabled = :enabled WHERE p.id = :id")
    int setEnabled(UUID id, boolean enabled);

    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext(concat('llm-prompt:', :task)))",
            nativeQuery = true)
    Integer lockPrompt(String task);

    @Query("SELECT p.checksum FROM PromptTemplateEntity p WHERE p.taskCode = :task AND p.version = :version")
    Optional<String> findChecksum(String task, String version);

    List<PromptTemplateEntity> findByEnabledTrueAndInputDomainOrderByTaskCode(String domain);

    Optional<PromptTemplateEntity> findByEnabledTrueAndTaskCodeAndInputDomain(String task, String domain);

    Optional<PromptTemplateEntity> findByEnabledTrueAndTaskCode(String task);

    boolean existsByIdAndTaskCode(UUID id, String task);

    List<PromptTemplateEntity> findByTaskCodeOrderByCreatedAtDescIdAsc(String task);
}
