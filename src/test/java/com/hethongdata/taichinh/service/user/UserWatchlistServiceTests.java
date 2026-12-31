package com.hethongdata.taichinh.service.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.dto.user.UserWatchlistDtos.WatchlistItem;
import com.hethongdata.taichinh.entity.account.AccountEntity;
import com.hethongdata.taichinh.entity.account.RoleEntity;
import com.hethongdata.taichinh.entity.account.UserWatchlistItemEntity;
import com.hethongdata.taichinh.repository.jpa.account.AccountJpaRepository;
import com.hethongdata.taichinh.repository.jpa.account.UserWatchlistItemJpaRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

class UserWatchlistServiceTests {
    @Test
    @SuppressWarnings("unchecked")
    void guestWatchlistUsesSevenDayRedisTtl() {
        AccountJpaRepository accounts = mock(AccountJpaRepository.class);
        UserWatchlistItemJpaRepository items = mock(UserWatchlistItemJpaRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);

        UserWatchlistService service = new UserWatchlistService(accounts, items, redis, new ObjectMapper());
        var added = service.addGuestItem(null, new WatchlistItem("fpt", "hose", "FPT Corp"));

        assertThat(added.guestId()).isNotBlank();
        assertThat(added.response().mode()).isEqualTo("GUEST");
        assertThat(added.response().ttlDays()).isEqualTo(7);
        assertThat(added.response().items()).containsExactly(new WatchlistItem("FPT", "HOSE", "FPT Corp"));
        verify(redis).execute(any(RedisScript.class), eq(List.of("financial:watchlist:guest:" + added.guestId())),
                eq(""), any(String.class), eq(String.valueOf(Duration.ofDays(7).toSeconds())));
    }

    @Test
    void accountWatchlistPersistsPermanentlyInDatabase() {
        AccountJpaRepository accounts = mock(AccountJpaRepository.class);
        UserWatchlistItemJpaRepository items = mock(UserWatchlistItemJpaRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);

        UUID accountId = UUID.randomUUID();
        AccountEntity account = new AccountEntity(accountId, accountId, "alice", "alice@example.com", "ACTIVE", "hash", mock(RoleEntity.class));
        when(accounts.findTop2ByUsername("alice")).thenReturn(List.of(account));
        when(accounts.lockForWatchlistUpdate(accountId)).thenReturn(Optional.of(account));
        when(items.findAllByAccountIdOrderByCreatedAtAsc(accountId)).thenReturn(List.of());

        UserWatchlistService service = new UserWatchlistService(accounts, items, redis, new ObjectMapper());
        var auth = UsernamePasswordAuthenticationToken.authenticated(
                "alice", null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        var result = service.addAccountItem(auth, new WatchlistItem("VNM", "HOSE", "Vinamilk"));

        assertThat(result.mode()).isEqualTo("ACCOUNT");
        assertThat(result.ttlDays()).isNull();
        assertThat(result.items()).containsExactly(new WatchlistItem("VNM", "HOSE", "Vinamilk"));
        verify(items).insertIgnore(any(UUID.class), eq(accountId), eq("VNM"), eq("HOSE"), eq("Vinamilk"), any(Instant.class));
        verifyNoInteractions(redis);
    }

    @Test
    void replacingWatchlistFlushesOldRowsBeforeInsertingOverlappingSymbols() {
        var accounts = mock(AccountJpaRepository.class);
        var items = mock(UserWatchlistItemJpaRepository.class);
        UUID accountId = UUID.randomUUID();
        var account = new AccountEntity(accountId, accountId, "alice", "alice@example.com", "ACTIVE", "hash", mock(RoleEntity.class));
        when(accounts.findTop2ByUsername("alice")).thenReturn(List.of(account));
        when(accounts.lockForWatchlistUpdate(accountId)).thenReturn(Optional.of(account));
        var service = new UserWatchlistService(accounts, items, mock(StringRedisTemplate.class), new ObjectMapper());
        var auth = UsernamePasswordAuthenticationToken.authenticated("alice", null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        var listing = new WatchlistItem("VNM", "HOSE", "Vinamilk");

        assertThat(service.replaceAccountWatchlist(auth, List.of(listing, listing)).items()).containsExactly(listing);
        var writes = inOrder(accounts, items);
        writes.verify(accounts).lockForWatchlistUpdate(accountId);
        writes.verify(items).deleteAllByAccountId(accountId);
        writes.verify(items).flush();
        writes.verify(items).saveAll(argThat(rows -> rows.iterator().next().getSymbol().equals("VNM")));
    }
}
