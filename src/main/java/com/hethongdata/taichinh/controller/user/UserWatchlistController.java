package com.hethongdata.taichinh.controller.user;

import com.hethongdata.taichinh.dto.user.UserWatchlistDtos.WatchlistImportRequest;
import com.hethongdata.taichinh.dto.user.UserWatchlistDtos.WatchlistItem;
import com.hethongdata.taichinh.dto.user.UserWatchlistDtos.WatchlistResponse;
import com.hethongdata.taichinh.service.user.UserWatchlistService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/watchlist")
public class UserWatchlistController {
    private final UserWatchlistService watchlist;

    public UserWatchlistController(UserWatchlistService watchlist) {
        this.watchlist = watchlist;
    }

    @GetMapping
    public ResponseEntity<WatchlistResponse> getWatchlist(
            Authentication authentication,
            @CookieValue(name = UserWatchlistService.GUEST_COOKIE_NAME, required = false) String guestCookie,
            HttpServletRequest request) {
        if (watchlist.isAuthenticated(authentication)) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(watchlist.getAccountWatchlist(authentication));
        }
        WatchlistResponse response = watchlist.getGuestWatchlist(guestCookie);
        var builder = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (guestCookie != null && !guestCookie.isBlank() && !response.items().isEmpty()) {
            builder.header(HttpHeaders.SET_COOKIE, buildGuestCookie(guestCookie, UserWatchlistService.GUEST_TTL, request).toString());
        }
        return builder.body(response);
    }

    @PostMapping("/items")
    public ResponseEntity<WatchlistResponse> addItem(
            Authentication authentication,
            @CookieValue(name = UserWatchlistService.GUEST_COOKIE_NAME, required = false) String guestCookie,
            @Valid @RequestBody WatchlistItem item,
            HttpServletRequest request) {
        if (watchlist.isAuthenticated(authentication)) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(watchlist.addAccountItem(authentication, item));
        }
        var result = watchlist.addGuestItem(guestCookie, item);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, buildGuestCookie(result.guestId(), UserWatchlistService.GUEST_TTL, request).toString())
                .body(result.response());
    }

    @DeleteMapping("/items")
    public ResponseEntity<WatchlistResponse> removeItem(
            Authentication authentication,
            @CookieValue(name = UserWatchlistService.GUEST_COOKIE_NAME, required = false) String guestCookie,
            @RequestParam @NotBlank @Pattern(regexp = "^[A-Za-z0-9._-]{1,20}$") String symbol,
            @RequestParam @NotBlank @Pattern(regexp = "^[A-Za-z0-9_-]{1,30}$") String exchange,
            HttpServletRequest request) {
        if (watchlist.isAuthenticated(authentication)) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(watchlist.removeAccountItem(authentication, symbol, exchange));
        }
        var result = watchlist.removeGuestItem(guestCookie, symbol, exchange);
        var builder = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (result.guestId() != null) {
            builder.header(HttpHeaders.SET_COOKIE, buildGuestCookie(result.guestId(), UserWatchlistService.GUEST_TTL, request).toString());
        }
        return builder.body(result.response());
    }

    @PostMapping("/import")
    public ResponseEntity<WatchlistResponse> importItems(
            Authentication authentication,
            @CookieValue(name = UserWatchlistService.GUEST_COOKIE_NAME, required = false) String guestCookie,
            @Valid @RequestBody WatchlistImportRequest body,
            HttpServletRequest request) {
        if (watchlist.isAuthenticated(authentication)) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(watchlist.replaceAccountWatchlist(authentication, body.items()));
        }
        var result = watchlist.replaceGuestWatchlist(guestCookie, body.items());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, buildGuestCookie(result.guestId(), UserWatchlistService.GUEST_TTL, request).toString())
                .body(result.response());
    }

    @PostMapping("/merge")
    public ResponseEntity<WatchlistResponse> mergeGuest(
            Authentication authentication,
            @CookieValue(name = UserWatchlistService.GUEST_COOKIE_NAME, required = false) String guestCookie,
            HttpServletRequest request) {
        if (!watchlist.isAuthenticated(authentication)) {
            return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
        }
        var result = watchlist.mergeGuestIntoAccount(authentication, guestCookie);
        // The service transaction (including afterCommit) has completed before this controller resumes.
        if (result.status() != UserWatchlistService.GuestMergeStatus.COMPLETE) {
            String reason = result.status() == UserWatchlistService.GuestMergeStatus.CAPACITY_PENDING
                    ? "Merge not applied; account and guest lists are unchanged. Free space in the watchlist and retry."
                    : "Account items saved; guest watchlist cleanup was not confirmed. Retry the merge.";
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, reason);
        }
        WatchlistResponse response = result.response();
        var builder = ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if (guestCookie != null && !guestCookie.isBlank()) {
            builder.header(HttpHeaders.SET_COOKIE, buildGuestCookie("", Duration.ZERO, request).toString());
        }
        return builder.body(response);
    }

    private static ResponseCookie buildGuestCookie(String value, Duration maxAge, HttpServletRequest request) {
        boolean https = request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
        return ResponseCookie.from(UserWatchlistService.GUEST_COOKIE_NAME, value)
                .httpOnly(true)
                .secure(https)
                .sameSite(https ? "None" : "Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
    }
}
