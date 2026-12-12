package com.hethongdata.taichinh.service.user;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.dto.user.UserWatchlistDtos.WatchlistItem;
import com.hethongdata.taichinh.dto.user.UserWatchlistDtos.WatchlistResponse;
import com.hethongdata.taichinh.entity.account.AccountEntity;
import com.hethongdata.taichinh.entity.account.UserWatchlistItemEntity;
import com.hethongdata.taichinh.repository.jpa.account.AccountJpaRepository;
import com.hethongdata.taichinh.repository.jpa.account.UserWatchlistItemJpaRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class UserWatchlistService {
    public static final int MAX_ITEMS = 100;
    public static final int GUEST_TTL_DAYS = 7;
    public static final Duration GUEST_TTL = Duration.ofDays(GUEST_TTL_DAYS);
    public static final String GUEST_COOKIE_NAME = "financial_guest_watchlist";
    private static final String GUEST_REDIS_PREFIX = "financial:watchlist:guest:";
    private static final TypeReference<List<WatchlistItem>> ITEM_LIST_TYPE = new TypeReference<>() {};

    private final AccountJpaRepository accounts;
    private final UserWatchlistItemJpaRepository items;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public UserWatchlistService(
            AccountJpaRepository accounts,
            UserWatchlistItemJpaRepository items,
            StringRedisTemplate redis,
            ObjectMapper json) {
        this.accounts = accounts;
        this.items = items;
        this.redis = redis;
        this.json = json;
    }

    public boolean isAuthenticated(Authentication authentication) {
        return authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }

    @Transactional(readOnly = true)
    public WatchlistResponse getAccountWatchlist(Authentication authentication) {
        AccountEntity account = requireAccount(authentication);
        return new WatchlistResponse("ACCOUNT", null, loadAccountItems(account.getId()));
    }

    @Transactional
    public WatchlistResponse addAccountItem(Authentication authentication, WatchlistItem input) {
        AccountEntity account = lockAccountForUpdate(authentication);
        WatchlistItem normalized = normalize(input);
        List<WatchlistItem> current = new ArrayList<>(loadAccountItems(account.getId()));
        boolean exists = current.stream()
                .anyMatch(row -> row.symbol().equals(normalized.symbol()) && row.exchange().equals(normalized.exchange()));
        if (!exists) {
            if (current.size() >= MAX_ITEMS) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "The watchlist limit of 100 symbols has been reached.");
            }
            items.insertIgnore(
                    UUID.randomUUID(),
                    account.getId(),
                    normalized.symbol(),
                    normalized.exchange(),
                    normalized.companyName(),
                    Instant.now());
            current.add(normalized);
        }
        return new WatchlistResponse("ACCOUNT", null, current);
    }

    @Transactional
    public WatchlistResponse removeAccountItem(Authentication authentication, String symbol, String exchange) {
        AccountEntity account = lockAccountForUpdate(authentication);
        items.deleteByAccountIdAndExchangeAndSymbol(
                account.getId(),
                exchange.trim().toUpperCase(Locale.ROOT),
                symbol.trim().toUpperCase(Locale.ROOT));
        return new WatchlistResponse("ACCOUNT", null, loadAccountItems(account.getId()));
    }

    @Transactional
    public WatchlistResponse replaceAccountWatchlist(Authentication authentication, List<WatchlistItem> rawItems) {
        AccountEntity account = lockAccountForUpdate(authentication);
        List<WatchlistItem> normalized = deduplicate(rawItems);
        items.deleteAllByAccountId(account.getId());
        // Hibernate can otherwise queue the replacement inserts ahead of the deletes.
        items.flush();
        Instant now = Instant.now();
        List<UserWatchlistItemEntity> entities = new ArrayList<>(normalized.size());
        for (int i = 0; i < normalized.size(); i++) {
            WatchlistItem item = normalized.get(i);
            entities.add(new UserWatchlistItemEntity(
                    UUID.randomUUID(), account.getId(), item.symbol(), item.exchange(), item.companyName(), now.plusMillis(i)));
        }
        items.saveAll(entities);
        return new WatchlistResponse("ACCOUNT", null, normalized);
    }

    @Transactional
    public WatchlistResponse mergeGuestIntoAccount(Authentication authentication, String guestCookie) {
        AccountEntity account = lockAccountForUpdate(authentication);
        UUID guestId = parseUuid(guestCookie);
        if (guestId != null) {
            List<WatchlistItem> guestItems = loadGuestItems(guestId, false);
            if (!guestItems.isEmpty()) {
                long existingCount = items.countByAccountId(account.getId());
                Instant now = Instant.now();
                int added = 0;
                for (WatchlistItem item : guestItems) {
                    if (existingCount + added >= MAX_ITEMS) break;
                    if (items.findByAccountIdAndExchangeAndSymbol(account.getId(), item.exchange(), item.symbol()).isEmpty()) {
                        items.save(new UserWatchlistItemEntity(
                                UUID.randomUUID(), account.getId(), item.symbol(), item.exchange(), item.companyName(), now.plusMillis(added)));
                        added++;
                    }
                }
            }
            redis.delete(GUEST_REDIS_PREFIX + guestId);
        }
        return new WatchlistResponse("ACCOUNT", null, loadAccountItems(account.getId()));
    }

    public WatchlistResponse getGuestWatchlist(String guestCookie) {
        UUID guestId = parseUuid(guestCookie);
        if (guestId == null) {
            return new WatchlistResponse("GUEST", GUEST_TTL_DAYS, List.of());
        }
        return new WatchlistResponse("GUEST", GUEST_TTL_DAYS, loadGuestItems(guestId, true));
    }

    public GuestWriteResult addGuestItem(String guestCookie, WatchlistItem input) {
        UUID guestId = Optional.ofNullable(parseUuid(guestCookie)).orElseGet(UUID::randomUUID);
        List<WatchlistItem> current = new ArrayList<>(loadGuestItems(guestId, false));
        WatchlistItem normalized = normalize(input);
        boolean exists = current.stream().anyMatch(row -> row.symbol().equals(normalized.symbol()) && row.exchange().equals(normalized.exchange()));
        if (!exists) {
            if (current.size() >= MAX_ITEMS) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "The watchlist limit of 100 symbols has been reached.");
            }
            current.add(normalized);
        }
        saveGuestItems(guestId, current);
        return new GuestWriteResult(guestId.toString(), new WatchlistResponse("GUEST", GUEST_TTL_DAYS, current));
    }

    public GuestWriteResult removeGuestItem(String guestCookie, String symbol, String exchange) {
        UUID guestId = parseUuid(guestCookie);
        if (guestId == null) {
            return new GuestWriteResult(null, new WatchlistResponse("GUEST", GUEST_TTL_DAYS, List.of()));
        }
        String normSymbol = symbol.trim().toUpperCase(Locale.ROOT);
        String normExchange = exchange.trim().toUpperCase(Locale.ROOT);
        List<WatchlistItem> next = loadGuestItems(guestId, false).stream()
                .filter(row -> !(row.symbol().equals(normSymbol) && row.exchange().equals(normExchange)))
                .toList();
        saveGuestItems(guestId, next);
        return new GuestWriteResult(guestId.toString(), new WatchlistResponse("GUEST", GUEST_TTL_DAYS, next));
    }

    public GuestWriteResult replaceGuestWatchlist(String guestCookie, List<WatchlistItem> rawItems) {
        UUID guestId = Optional.ofNullable(parseUuid(guestCookie)).orElseGet(UUID::randomUUID);
        List<WatchlistItem> normalized = deduplicate(rawItems);
        saveGuestItems(guestId, normalized);
        return new GuestWriteResult(guestId.toString(), new WatchlistResponse("GUEST", GUEST_TTL_DAYS, normalized));
    }

    private AccountEntity requireAccount(Authentication authentication) {
        var candidates = accounts.findTop2ByUsername(authentication.getName());
        if (candidates.size() != 1 || !"ACTIVE".equalsIgnoreCase(candidates.getFirst().getStatus())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account unavailable");
        }
        return candidates.getFirst();
    }

    private AccountEntity lockAccountForUpdate(Authentication authentication) {
        return accounts.lockForWatchlistUpdate(requireAccount(authentication).getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account unavailable"));
    }

    private List<WatchlistItem> loadAccountItems(UUID accountId) {
        return items.findAllByAccountIdOrderByCreatedAtAsc(accountId).stream()
                .map(row -> new WatchlistItem(row.getSymbol(), row.getExchange(), row.getCompanyName()))
                .toList();
    }

    private List<WatchlistItem> loadGuestItems(UUID guestId, boolean refreshTtl) {
        String key = GUEST_REDIS_PREFIX + guestId;
        String raw = redis.opsForValue().get(key);
        if (raw == null || raw.isBlank()) return List.of();
        if (refreshTtl) {
            redis.expire(key, GUEST_TTL);
        }
        try {
            return deduplicate(json.readValue(raw, ITEM_LIST_TYPE));
        } catch (Exception ex) {
            return List.of();
        }
    }

    private void saveGuestItems(UUID guestId, List<WatchlistItem> list) {
        try {
            redis.opsForValue().set(GUEST_REDIS_PREFIX + guestId, json.writeValueAsString(list), GUEST_TTL);
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not save the guest watchlist session.");
        }
    }

    private static List<WatchlistItem> deduplicate(List<WatchlistItem> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        Set<String> seen = new HashSet<>();
        List<WatchlistItem> result = new ArrayList<>();
        for (WatchlistItem item : raw) {
            if (item == null || item.symbol() == null || item.exchange() == null) continue;
            WatchlistItem normalized = normalize(item);
            String key = normalized.exchange() + ":" + normalized.symbol();
            if (seen.add(key)) {
                result.add(normalized);
                if (result.size() >= MAX_ITEMS) break;
            }
        }
        return result;
    }

    private static WatchlistItem normalize(WatchlistItem item) {
        String symbol = item.symbol().trim().toUpperCase(Locale.ROOT);
        String exchange = item.exchange().trim().toUpperCase(Locale.ROOT);
        String companyName = item.companyName() == null || item.companyName().isBlank()
                ? null : item.companyName().trim().substring(0, Math.min(item.companyName().trim().length(), 300));
        return new WatchlistItem(symbol, exchange, companyName);
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public record GuestWriteResult(String guestId, WatchlistResponse response) {}
}
