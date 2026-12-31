package com.hethongdata.taichinh.repository.jpa.account;

import com.hethongdata.taichinh.entity.account.AccountEntity;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface AccountJpaRepository extends JpaRepository<AccountEntity, UUID> {
    @EntityGraph(attributePaths = "role")
    Optional<AccountEntity> findByUserId(UUID userId);

    @EntityGraph(attributePaths = "role")
    List<AccountEntity> findTop2ByUsername(String username);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select account from AccountEntity account where account.id = :id")
    Optional<AccountEntity> lockForWatchlistUpdate(@Param("id") UUID id);

    boolean existsByUsernameIgnoreCase(String username);

    boolean existsByEmailIgnoreCase(String email);

    @Modifying
    @Transactional
    @Query(value = "INSERT INTO users (id, full_name) VALUES (:id, :fullName)", nativeQuery = true)
    int insertUserProfile(@Param("id") UUID id, @Param("fullName") String fullName);

    @Modifying
    @Transactional
    @Query("""
        update AccountEntity account set account.passwordHash = :replacement
        where account.id = :id and account.passwordHash = :previous and upper(account.status) = 'ACTIVE'
        """)
    int replacePasswordHash(UUID id, String previous, String replacement);
}
