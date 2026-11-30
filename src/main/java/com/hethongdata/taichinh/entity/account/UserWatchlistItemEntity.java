package com.hethongdata.taichinh.entity.account;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;

@Entity
@Table(name = "user_watchlist_items")
@Getter
public class UserWatchlistItemEntity {
    @Id
    private UUID id;

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Column(nullable = false, length = 20)
    private String symbol;

    @Column(nullable = false, length = 30)
    private String exchange;

    @Column(name = "company_name", length = 300)
    private String companyName;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected UserWatchlistItemEntity() {}

    public UserWatchlistItemEntity(UUID id, UUID accountId, String symbol, String exchange, String companyName, Instant createdAt) {
        this.id = id;
        this.accountId = accountId;
        this.symbol = symbol;
        this.exchange = exchange;
        this.companyName = companyName;
        this.createdAt = createdAt;
    }
}
