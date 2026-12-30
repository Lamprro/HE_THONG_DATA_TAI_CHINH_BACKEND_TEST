package com.hethongdata.taichinh.service.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.dto.user.UserWatchlistDtos.WatchlistItem;
import com.hethongdata.taichinh.entity.account.AccountEntity;
import com.hethongdata.taichinh.entity.account.RoleEntity;
import com.hethongdata.taichinh.entity.account.UserWatchlistItemEntity;
import com.hethongdata.taichinh.repository.jpa.account.AccountJpaRepository;
import com.hethongdata.taichinh.repository.jpa.account.UserWatchlistItemJpaRepository;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real Spring synchronization lifecycle; repositories and Redis are deterministic in-memory mocks. */
class UserWatchlistMergeTransactionTests {
    private static final String RAW = "[{\"symbol\":\"FPT\",\"exchange\":\"HOSE\",\"companyName\":\"FPT Corp\"}]";
    private static final String NEW_RAW = "[{\"symbol\":\"VNM\",\"exchange\":\"HOSE\",\"companyName\":null}]";

    @Test void rollbackAndCommitFailureLeaveOriginalGuestList() {
        var f = new Fixture();
        f.tx.executeWithoutResult(status -> {
            f.merge(); assertThat(f.raw).isEqualTo(RAW); status.setRollbackOnly();
        });
        assertThat(f.committed).isEmpty();
        assertThat(f.raw).isEqualTo(RAW);
        assertThat(f.cleanupCalls).isZero();
        f.failCommit = true;
        assertThatThrownBy(() -> f.tx.execute(status -> f.merge())).isInstanceOf(TransactionSystemException.class);
        assertThat(f.committed).isEmpty();
        assertThat(f.raw).isEqualTo(RAW);
        assertThat(f.cleanupCalls).isZero();
    }

    @Test void commitDeletesOnlyAfterDatabaseCommitAndRetryDoesNotDuplicate() {
        var f = new Fixture();
        var response = f.tx.execute(status -> {
            var result = f.merge();
            assertThat(f.raw).isEqualTo(RAW);
            assertThat(f.cleanupCalls).isZero();
            return result;
        });
        assertThat(response.status()).isEqualTo(UserWatchlistService.GuestMergeStatus.COMPLETE);
        assertThat(response.response().mode()).isEqualTo("ACCOUNT");
        assertThat(response.response().items()).containsExactly(new WatchlistItem("FPT","HOSE","FPT Corp"));
        assertThat(f.committed).hasSize(1);
        assertThat(f.raw).isNull();
        assertThat(f.cleanupCalls).isEqualTo(1);
        // A repeated stale cookie after successful cleanup remains a no-op.
        assertThat(f.tx.execute(status -> f.merge()).response().items()).hasSize(1);
        assertThat(f.committed).hasSize(1);
        assertThat(f.cleanupCalls).isEqualTo(1);
        verify(f.items,times(1)).save(any(UserWatchlistItemEntity.class));
    }

    @Test void redisFailureAfterCommitDoesNotMisreportAndRetryIsSafe() {
        var f = new Fixture();
        f.failCleanup = true;
        var response = f.tx.execute(status -> f.merge());
        assertThat(response.status()).isEqualTo(UserWatchlistService.GuestMergeStatus.CLEANUP_PENDING);
        assertThat(response.response().items()).hasSize(1);
        assertThat(f.committed).hasSize(1);
        assertThat(f.raw).isEqualTo(RAW);
        f.failCleanup = false;
        assertThat(f.tx.execute(status -> f.merge()).response().items()).hasSize(1);
        assertThat(f.raw).isNull();
        verify(f.items,times(1)).save(any(UserWatchlistItemEntity.class));
    }

    @Test void concurrentGuestUpdateIsNotDeletedByOldSnapshot() {
        var f = new Fixture();
        var result = f.tx.execute(status -> {
            var merged = f.merge();
            f.raw = NEW_RAW;
            return merged;
        });
        assertThat(result.status()).isEqualTo(UserWatchlistService.GuestMergeStatus.CLEANUP_PENDING);
        assertThat(f.committed).hasSize(1);
        assertThat(f.raw).isEqualTo(NEW_RAW);
        assertThat(f.cleanupCalls).isEqualTo(1);
        assertThat(f.tx.execute(status -> f.merge()).response().items()).hasSize(2);
        assertThat(f.raw).isNull();
    }

    @Test void capacityRetainsGuestSnapshotUntilAllDistinctItemsFit() {
        var f = new Fixture();
        for (int i=0;i<100;i++) f.committed.add(new UserWatchlistItemEntity(
            UUID.randomUUID(), f.accountId, "A"+i, "HOSE", null, java.time.Instant.now()));
        var full = f.tx.execute(status -> f.merge());
        assertThat(full.status()).isEqualTo(UserWatchlistService.GuestMergeStatus.CAPACITY_PENDING);
        assertThat(f.raw).isEqualTo(RAW);
        assertThat(f.cleanupCalls).isZero();
        f.committed.removeLast();
        var retry = f.tx.execute(status -> f.merge());
        assertThat(retry.status()).isEqualTo(UserWatchlistService.GuestMergeStatus.COMPLETE);
        assertThat(f.committed).hasSize(100);
        assertThat(f.raw).isNull();
    }

    @Test void unionOf101RejectsAllThenRetryMergesExactly100() {
        var f = new Fixture();
        for (int i=0;i<99;i++) f.committed.add(new UserWatchlistItemEntity(
            UUID.randomUUID(), f.accountId, "A"+i, "HOSE", null, java.time.Instant.now()));
        f.raw = """
                [{"symbol":"FPT","exchange":"HOSE"},{"symbol":"VNM","exchange":"HOSE"},{"symbol":"A0","exchange":"HOSE"}]
                """;
        String snapshot = f.raw;
        var before = List.copyOf(f.committed);
        var failed = f.tx.execute(status -> f.merge());
        assertThat(failed.status()).isEqualTo(UserWatchlistService.GuestMergeStatus.CAPACITY_PENDING);
        assertThat(f.committed).containsExactlyElementsOf(before);
        assertThat(f.raw).isEqualTo(snapshot);
        assertThat(f.cleanupCalls).isZero();
        verify(f.items, never()).save(any(UserWatchlistItemEntity.class));

        // Free one non-duplicate slot, then retry the three-item snapshot unchanged.
        f.committed.removeLast();
        var retried = f.tx.execute(status -> f.merge());
        assertThat(retried.status()).isEqualTo(UserWatchlistService.GuestMergeStatus.COMPLETE);
        assertThat(f.committed).hasSize(100);
        assertThat(f.committed.stream().map(e -> e.getExchange()+":"+e.getSymbol()).toList())
            .doesNotHaveDuplicates().contains("HOSE:A0","HOSE:FPT","HOSE:VNM");
        assertThat(f.raw).isNull();
        assertThat(f.cleanupCalls).isEqualTo(1);
        verify(f.items, times(2)).save(any(UserWatchlistItemEntity.class));
    }
    @Test void fullAccountWithOnlyDuplicatesClearsGuest() {
        var f = new Fixture();
        for (int i=0;i<99;i++) f.committed.add(new UserWatchlistItemEntity(
            UUID.randomUUID(), f.accountId, "A"+i, "HOSE", null, java.time.Instant.now()));
        f.committed.add(new UserWatchlistItemEntity(UUID.randomUUID(), f.accountId, "FPT", "HOSE", null, java.time.Instant.now()));
        var result = f.tx.execute(status -> f.merge());
        assertThat(result.status()).isEqualTo(UserWatchlistService.GuestMergeStatus.COMPLETE);
        assertThat(f.raw).isNull();
        assertThat(f.committed).hasSize(100);
    }

    @Test void malformedSnapshotRetainedNotTreatedAsEmpty() {
        var f = new Fixture();
        f.raw = "invalid-json";
        assertThatThrownBy(() -> f.tx.execute(status -> f.merge()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(f.raw).isEqualTo("invalid-json");
        assertThat(f.committed).isEmpty();
        assertThat(f.cleanupCalls).isZero();
    }

    @Test void pendingMergeNeverExpiresCookieAtHttpBoundary() throws Exception {
        var service = mock(UserWatchlistService.class);
        when(service.isAuthenticated(any())).thenReturn(true);
        var auth = UsernamePasswordAuthenticationToken.authenticated("alice",null,List.of(new SimpleGrantedAuthority("ROLE_USER")));
        var cookie = new jakarta.servlet.http.Cookie(UserWatchlistService.GUEST_COOKIE_NAME, UUID.randomUUID().toString());
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.hethongdata.taichinh.controller.user.UserWatchlistController(service)).build();
        var account = new com.hethongdata.taichinh.dto.user.UserWatchlistDtos.WatchlistResponse("ACCOUNT",null,List.of());
        for (var state : List.of(UserWatchlistService.GuestMergeStatus.CAPACITY_PENDING,UserWatchlistService.GuestMergeStatus.CLEANUP_PENDING)) {
            when(service.mergeGuestIntoAccount(any(),eq(cookie.getValue()))).thenReturn(
                new UserWatchlistService.GuestMergeResult(account,new java.util.concurrent.atomic.AtomicReference<>(state)));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/watchlist/merge").principal(auth).cookie(cookie))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().doesNotExist("Set-Cookie"))
                .andExpect(result -> {
                    var error = (org.springframework.web.server.ResponseStatusException) result.getResolvedException();
                    if (state == UserWatchlistService.GuestMergeStatus.CAPACITY_PENDING) {
                        assertThat(error.getReason()).contains("Merge not applied", "unchanged").doesNotContain("saved");
                    } else {
                        assertThat(error.getReason()).contains("Account items saved", "Retry");
                    }
                });
        }
        when(service.mergeGuestIntoAccount(any(),eq(cookie.getValue()))).thenReturn(
            new UserWatchlistService.GuestMergeResult(account,new java.util.concurrent.atomic.AtomicReference<>(UserWatchlistService.GuestMergeStatus.COMPLETE)));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/watchlist/merge").principal(auth).cookie(cookie))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Set-Cookie",org.hamcrest.Matchers.containsString("Max-Age=0")));
    }

    private static class Fixture {
        final UUID accountId = UUID.randomUUID(), guestId = UUID.randomUUID();
        final String key = "financial:watchlist:guest:" + guestId;
        final AccountJpaRepository accounts = mock(AccountJpaRepository.class);
        final UserWatchlistItemJpaRepository items = mock(UserWatchlistItemJpaRepository.class);
        final StringRedisTemplate redis = mock(StringRedisTemplate.class);
        final UserWatchlistService service = new UserWatchlistService(accounts,items,redis,new ObjectMapper());
        final List<UserWatchlistItemEntity> committed = new ArrayList<>(), pending = new ArrayList<>();
        final TransactionTemplate tx;
        String raw = RAW;
        int cleanupCalls;
        boolean failCommit, failCleanup, databaseCommitted;

        @SuppressWarnings("unchecked") Fixture() {
            var account = new AccountEntity(accountId,accountId,"alice","alice@example.invalid","ACTIVE","hash",mock(RoleEntity.class));
            when(accounts.findTop2ByUsername("alice")).thenReturn(List.of(account));
            when(accounts.lockForWatchlistUpdate(accountId)).thenReturn(Optional.of(account));
            var ops = (ValueOperations<String,String>) mock(ValueOperations.class);
            when(redis.opsForValue()).thenReturn(ops);
            when(ops.get(key)).thenAnswer(inv -> raw);
            when(items.countByAccountId(accountId)).thenAnswer(inv -> (long) current().size());
            when(items.findByAccountIdAndExchangeAndSymbol(eq(accountId),anyString(),anyString())).thenAnswer(inv -> current().stream()
                .filter(e -> e.getExchange().equals(inv.getArgument(1)) && e.getSymbol().equals(inv.getArgument(2))).findFirst());
            when(items.save(any(UserWatchlistItemEntity.class))).thenAnswer(inv -> {
                var entity = inv.<UserWatchlistItemEntity>getArgument(0); pending.add(entity); return entity;
            });
            when(items.findAllByAccountIdOrderByCreatedAtAsc(accountId)).thenAnswer(inv -> current());
            when(redis.execute(any(RedisScript.class),eq(List.of(key)),anyString())).thenAnswer(inv -> {
                assertThat(databaseCommitted).isTrue();
                var script = inv.<RedisScript<Long>>getArgument(0);
                assertThat(script.getScriptAsString()).contains("redis.call('GET', KEYS[1]) == ARGV[1]","redis.call('DEL', KEYS[1])");
                cleanupCalls++;
                if (failCleanup) throw new IllegalStateException("fixture Redis unavailable");
                if (!Objects.equals(raw,inv.getArgument(2))) return 0L;
                raw = null; return 1L;
            });
            var manager = new AbstractPlatformTransactionManager() {
                @Override protected Object doGetTransaction() {return new Object();}
                @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
                    pending.clear(); databaseCommitted = false;
                }
                @Override protected void doCommit(DefaultTransactionStatus status) {
                    if (failCommit) {pending.clear(); throw new TransactionSystemException("fixture commit failed");}
                    committed.addAll(pending); pending.clear(); databaseCommitted = true;
                }
                @Override protected void doRollback(DefaultTransactionStatus status) {pending.clear();}
            };
            tx = new TransactionTemplate(manager);
        }
        private List<UserWatchlistItemEntity> current() {
            var all = new ArrayList<>(committed); all.addAll(pending); return all;
        }
        private UserWatchlistService.GuestMergeResult merge() {
            var auth = UsernamePasswordAuthenticationToken.authenticated("alice",null,List.of(new SimpleGrantedAuthority("ROLE_USER")));
            return service.mergeGuestIntoAccount(auth,guestId.toString());
        }
    }
}
