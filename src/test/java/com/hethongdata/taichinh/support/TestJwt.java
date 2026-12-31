package com.hethongdata.taichinh.support;

import com.hethongdata.taichinh.entity.account.AccountEntity;
import com.hethongdata.taichinh.entity.account.RoleEntity;
import com.hethongdata.taichinh.jwt.JwtService;
import com.hethongdata.taichinh.repository.jpa.account.AccountJpaRepository;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

public final class TestJwt {
    private static final String TEST_KEY = "fake local financial JWT fixture key only";
    public static final String PROPERTY = "financial.security.jwt-secret=" + TEST_KEY;
    private static final JwtService TOKENS = new JwtService(TEST_KEY, mock(StringRedisTemplate.class));

    public static final java.util.UUID USER_ID = java.util.UUID.randomUUID();

    private record Account(String username, String role) {}
    private static final Map<UUID, Account> ACCOUNTS = new ConcurrentHashMap<>();

    private TestJwt() {}

    public static String admin() {
        return accessToken("operator", "ADMIN");
    }

    /** Signs in as an account holding that role. One account has one role, so other roles get their own account. */
    public static String accessToken(String requested, String role) {
        String username = "ADMIN".equals(role) ? requested : requested + "." + role.toLowerCase(java.util.Locale.ROOT);
        UUID userId = "operator".equals(username) ? USER_ID : UUID.nameUUIDFromBytes(username.getBytes());
        ACCOUNTS.put(userId, new Account(username, role));
        return TOKENS.issue(UsernamePasswordAuthenticationToken.authenticated(username, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))), username + "@example.test", userId).getTokenValue();
    }

    /** Backs the issued tokens with accounts for tests that run without a database. */
    public static AccountJpaRepository accounts(AccountJpaRepository repository) {
        when(repository.findByUserId(any())).thenAnswer(call -> Optional.ofNullable(ACCOUNTS.get(call.<UUID>getArgument(0)))
                .map(account -> {
                    var role = mock(RoleEntity.class);
                    when(role.getCode()).thenReturn(account.role());
                    return new AccountEntity(UUID.randomUUID(), call.getArgument(0), account.username(),
                            account.username() + "@example.test", "ACTIVE", "unused", role);
                }));
        return repository;
    }

    public static AccountJpaRepository accounts() {
        return accounts(mock(AccountJpaRepository.class));
    }

    /** Backs the operator tokens with real rows in a disposable test schema. */
    static void seedAccounts(Connection connection, String schema) throws Exception {
        try (var sql = connection.createStatement()) {
            for (String table : List.of("roles", "accounts"))
                sql.execute("CREATE TABLE IF NOT EXISTS " + schema + "." + table + " (LIKE public." + table + " INCLUDING ALL)");
            sql.execute("INSERT INTO " + schema + ".roles SELECT * FROM public.roles ON CONFLICT DO NOTHING");
        }
        accessToken("operator", "ADMIN");
        accessToken("operator", "USER");
        try (var insert = connection.prepareStatement("INSERT INTO " + schema + ".accounts(id,user_id,username,email,password_hash,role_id)"
                + " SELECT ?,?,?,?,'unused',id FROM " + schema + ".roles WHERE code=?")) {
            for (var entry : ACCOUNTS.entrySet()) {
                var account = entry.getValue();
                if (!account.username().startsWith("operator")) continue;
                insert.setObject(1, UUID.randomUUID());
                insert.setObject(2, entry.getKey());
                insert.setString(3, account.username());
                insert.setString(4, account.username() + "@example.test");
                insert.setString(5, account.role());
                insert.executeUpdate();
            }
        }
    }
}
