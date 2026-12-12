package com.hethongdata.taichinh.repository.jpa.admin;

import com.hethongdata.taichinh.entity.admin.AdminCommandEntity;
import java.util.UUID;
import jakarta.persistence.QueryHint;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DatabaseProbeRepository extends JpaRepository<AdminCommandEntity, UUID> {
  @QueryHints(@QueryHint(name = "jakarta.persistence.query.timeout", value = "2000"))
  @Query(value = "select 1", nativeQuery = true)
  int probe();
}
