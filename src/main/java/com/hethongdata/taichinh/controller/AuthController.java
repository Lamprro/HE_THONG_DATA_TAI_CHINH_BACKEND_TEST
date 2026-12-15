package com.hethongdata.taichinh.controller;

import com.hethongdata.taichinh.dto.auth.AuthDtos.CurrentUserResponse;
import com.hethongdata.taichinh.dto.auth.AuthDtos.LoginRequest;
import com.hethongdata.taichinh.dto.auth.AuthDtos.LoginResponse;
import com.hethongdata.taichinh.dto.auth.AuthDtos.RegisterRequest;
import com.hethongdata.taichinh.jwt.JwtService;
import com.hethongdata.taichinh.security.AccountSecurityService;
import jakarta.validation.Valid;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AccountSecurityService accounts;
    private final JwtService tokens;

    public AuthController(AccountSecurityService accounts, JwtService tokens) {
        this.accounts = accounts;
        this.tokens = tokens;
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt token) {
        try {
            tokens.revoke(token);
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        } catch (DataAccessException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Authentication is temporarily unavailable");
        }
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        try {
            var authentication = accounts.authenticate(request.username().trim(), request.password());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(issueLogin(authentication));
        } catch (BadCredentialsException | DisabledException denied) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
        }
    }

    @PostMapping("/register")
    public ResponseEntity<LoginResponse> register(@Valid @RequestBody RegisterRequest request) {
        var authentication = accounts.registerUser(request.username(), request.password(), request.email());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(issueLogin(authentication));
    }

    private LoginResponse issueLogin(Authentication authentication) {
        String email = accounts.authenticatedEmail(authentication);
        var token = tokens.issue(authentication, email, accounts.authenticatedUserId(authentication));
        return new LoginResponse(token.getTokenValue(), "Bearer", token.getExpiresAt(), profile(authentication, email));
    }

    @GetMapping("/me")
    public ResponseEntity<CurrentUserResponse> me(Authentication authentication) {
        String email = authentication.getPrincipal() instanceof Jwt principal
                ? principal.getClaimAsString("email") : null;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(profile(authentication, email));
    }

    private static CurrentUserResponse profile(Authentication authentication, String email) {
        var authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).sorted().toList();
        return new CurrentUserResponse(authentication.isAuthenticated(), authentication.getName(), email, authorities);
    }
}
