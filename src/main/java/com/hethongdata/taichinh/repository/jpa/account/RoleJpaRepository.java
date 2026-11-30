package com.hethongdata.taichinh.repository.jpa.account;

import com.hethongdata.taichinh.entity.account.RoleEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RoleJpaRepository extends JpaRepository<RoleEntity, Long> {
    @Query("select r from RoleEntity r where upper(r.code) in ('USER', 'ROLE_USER')")
    Optional<RoleEntity> findUserRole();
}
