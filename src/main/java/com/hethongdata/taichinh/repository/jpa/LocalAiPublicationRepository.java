package com.hethongdata.taichinh.repository.jpa;

import com.hethongdata.taichinh.entity.master.SecurityEntity;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

public interface LocalAiPublicationRepository extends JpaRepository<SecurityEntity, UUID> {
    interface AdminPublication {
        String getSymbol();
        String getExchange();
        String getCompany();
        String getVersion();
        LocalDate getCutoff();
        boolean getVisible();
    }

    @Query(value = """
            SELECT s.symbol, s.exchange, c.legal_name AS company, f.package_version AS version, f.cutoff, f.visible
            FROM local_ai_public_forecasts f JOIN securities s ON s.id=f.security_id
            LEFT JOIN companies c ON c.id=s.company_id
            WHERE s.symbol LIKE concat(:symbol,'%')
            ORDER BY f.published_at DESC, f.security_id, f.package_version DESC
            """, countQuery = """
            SELECT count(*) FROM local_ai_public_forecasts f JOIN securities s ON s.id=f.security_id
            WHERE s.symbol LIKE concat(:symbol,'%')
            """, nativeQuery = true)
    Page<AdminPublication> managed(String symbol, Pageable pageable);

    @Transactional @Modifying
    @Query(value = """
            UPDATE local_ai_public_forecasts SET visible=true, changed_by=:actor
            WHERE security_id=:security AND package_version=:version AND NOT visible
            """, nativeQuery = true)
    int restore(UUID security, String version, String actor);

    @Query(value = """
            SELECT CAST(public_result || jsonb_build_object('packageVersion', package_version) AS text)
            FROM local_ai_public_forecasts
            WHERE security_id=:security AND visible
            ORDER BY cutoff DESC, published_at DESC, package_version DESC
            """, countQuery = """
            SELECT count(*) FROM local_ai_public_forecasts WHERE security_id=:security AND visible
            """, nativeQuery = true)
    Page<String> published(UUID security, Pageable pageable);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM local_ai_public_forecasts
                WHERE security_id=:security AND package_version=:version AND visible)
            """, nativeQuery = true)
    boolean visible(UUID security, String version);

    @Transactional @Modifying
    @Query(value = """
            INSERT INTO local_ai_public_forecasts(security_id, package_version, cutoff, public_result, visible, changed_by)
            VALUES (:security, :version, :cutoff, CAST(:data AS jsonb), true, :actor)
            ON CONFLICT (security_id, package_version) DO UPDATE SET visible=true, changed_by=EXCLUDED.changed_by
            WHERE NOT local_ai_public_forecasts.visible
            """, nativeQuery = true)
    void show(UUID security, String version, LocalDate cutoff, String data, String actor);

    @Transactional @Modifying
    @Query(value = """
            UPDATE local_ai_public_forecasts SET visible=false, changed_by=:actor
            WHERE security_id=:security AND package_version=:version AND visible
            """, nativeQuery = true)
    void hide(UUID security, String version, String actor);
}
