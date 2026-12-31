package com.hethongdata.taichinh.security;

import com.hethongdata.taichinh.entity.account.AccountEntity;
import com.hethongdata.taichinh.jwt.JwtService;
import com.hethongdata.taichinh.repository.jpa.account.AccountJpaRepository;
import com.hethongdata.taichinh.repository.jpa.account.RoleJpaRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountSecurityService {
    private final ProviderManager authentication;
    private final AccountJpaRepository accounts;
    private final RoleJpaRepository roles;
    private final PasswordEncoder passwords;

    public AccountSecurityService(AccountJpaRepository accounts, PasswordEncoder passwords) {
        this(accounts, null, passwords);
    }

    @Autowired
    public AccountSecurityService(
            AccountJpaRepository accounts,
            ObjectProvider<RoleJpaRepository> roles,
            PasswordEncoder passwords) {
        this.accounts = accounts;
        this.roles = roles != null ? roles.getIfAvailable() : null;
        this.passwords = passwords;
        var provider = new DaoAuthenticationProvider(username -> {
            var candidates = accounts.findTop2ByUsername(username);
            if (candidates.size() != 1 || !"ACTIVE".equalsIgnoreCase(candidates.getFirst().getStatus())) {
                throw new UsernameNotFoundException("Account unavailable");
            }
            var account = candidates.getFirst();
            if (account.getUserId() == null) {
                throw new UsernameNotFoundException("Account profile unavailable");
            }
            var role = roleOf(account);
            if (!List.of("ADMIN", "USER").contains(role)) {
                throw new UsernameNotFoundException("Account role unavailable");
            }
            return new AccountPrincipal(account.getId(), account.getUserId(), account.getUsername(), account.getEmail(),
                    account.getPasswordHash(), role);
        });
        provider.setPasswordEncoder(passwords);
        provider.setUserDetailsPasswordService((details, hash) -> {
            var principal = (AccountPrincipal) details;
            if (accounts.replacePasswordHash(principal.id, principal.getPassword(), hash) != 1) {
                throw new BadCredentialsException("Account credentials changed");
            }
            return new AccountPrincipal(principal.id, principal.userId, principal.getUsername(), principal.email(), hash, principal.role);
        });
        this.authentication = new ProviderManager(provider);
    }

    private static String roleOf(AccountEntity account) {
        return account.getRole().getCode().toUpperCase(Locale.ROOT).replaceFirst("^ROLE_", "");
    }

    /**
     * Authenticates a verified token as its account is now: the role claim only records the role at login.
     * Any lookup failure denies access.
     */
    public AbstractAuthenticationToken currentAuthentication(Jwt token) {
        AccountEntity account;
        try {
            account = accounts.findByUserId(JwtService.userId(token)).orElse(null);
        } catch (RuntimeException unavailable) {
            throw new OAuth2AuthenticationException(new OAuth2Error("temporarily_unavailable"), unavailable);
        }
        if (account == null || !"ACTIVE".equalsIgnoreCase(account.getStatus())
                || !token.getSubject().equals(account.getUsername())) {
            throw new InvalidBearerTokenException("Account unavailable");
        }
        return new JwtAuthenticationToken(token,
                List.of(new SimpleGrantedAuthority("ROLE_" + roleOf(account))), account.getUsername());
    }

    public Authentication authenticate(String username, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BadCredentialsException("Invalid credentials");
        }
        return authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(username, password));
    }

    static final class AccountPrincipal extends User {
        private final UUID id;
        private final UUID userId;
        private final String email;
        private final String role;

        AccountPrincipal(UUID id, UUID userId, String username, String email, String hash, String role) {
            super(username, hash, true, true, true, true, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
            this.id = id;
            this.userId = userId;
            this.email = email;
            this.role = role;
        }

        String email() { return email; }
    }

    public UUID authenticatedUserId(Authentication authentication) {
        return ((AccountPrincipal) authentication.getPrincipal()).userId;
    }

    public String authenticatedEmail(Authentication authentication) {
        return ((AccountPrincipal) authentication.getPrincipal()).email();
    }

    @Transactional
    public Authentication registerUser(String rawUsername, String password, String rawEmail) {
        String username = rawUsername.trim();
        String email = (rawEmail == null || rawEmail.isBlank())
                ? username.toLowerCase(Locale.ROOT) + "@user.local"
                : rawEmail.trim();
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password exceeds 72 bytes");
        }
        if (accounts.existsByUsernameIgnoreCase(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
        }
        if (accounts.existsByEmailIgnoreCase(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already in use");
        }
        if (roles == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "User role unavailable");
        }
        var role = roles.findUserRole()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "User role unavailable"));
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        accounts.insertUserProfile(userId, username);
        var entity = new AccountEntity(accountId, userId, username, email, "ACTIVE", passwords.encode(password), role);
        accounts.save(entity);
        var principal = new AccountPrincipal(accountId, userId, username, email, entity.getPasswordHash(), "USER");
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }
}
