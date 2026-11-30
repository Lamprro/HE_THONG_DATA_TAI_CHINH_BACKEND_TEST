package com.hethongdata.taichinh.repository.jpa.account;

import com.hethongdata.taichinh.entity.account.UserWatchlistItemEntity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserWatchlistItemJpaRepository extends JpaRepository<UserWatchlistItemEntity, UUID> {
    List<UserWatchlistItemEntity> findAllByAccountIdOrderByCreatedAtAsc(UUID accountId);

    Optional<UserWatchlistItemEntity> findByAccountIdAndExchangeAndSymbol(UUID accountId, String exchange, String symbol);

    void deleteByAccountIdAndExchangeAndSymbol(UUID accountId, String exchange, String symbol);

    @Modifying
    @Query(value = """
        INSERT INTO user_watchlist_items (id, account_id, symbol, exchange, company_name, created_at)
        VALUES (:id, :accountId, :symbol, :exchange, :companyName, :createdAt)
        ON CONFLICT (account_id, exchange, symbol) DO NOTHING
        """, nativeQuery = true)
    int insertIgnore(
            @Param("id") UUID id,
            @Param("accountId") UUID accountId,
            @Param("symbol") String symbol,
            @Param("exchange") String exchange,
            @Param("companyName") String companyName,
            @Param("createdAt") Instant createdAt);

    long countByAccountId(UUID accountId);

    void deleteAllByAccountId(UUID accountId);
}
