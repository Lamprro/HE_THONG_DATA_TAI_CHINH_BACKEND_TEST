package com.hethongdata.taichinh.repository.jpa.admin;

import com.hethongdata.taichinh.entity.admin.AdminCommandEntity;
import java.util.UUID;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AdvisoryLockRepository extends JpaRepository<AdminCommandEntity, UUID> {
  @Query(value = "select pg_try_advisory_xact_lock(hashtext(:key))", nativeQuery = true)
  boolean tryLock(@Param("key") String key);
}
