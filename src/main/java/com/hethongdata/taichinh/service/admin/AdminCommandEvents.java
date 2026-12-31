package com.hethongdata.taichinh.service.admin;

import com.hethongdata.taichinh.security.AccountSecurityService;
import com.hethongdata.taichinh.security.SecurityConfiguration;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class AdminCommandEvents {
    private final Map<SseEmitter, Jwt> subscribers = new ConcurrentHashMap<>();
    private final AccountSecurityService accounts;
    private final ThreadPoolExecutor delivery = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), new ThreadPoolExecutor.DiscardOldestPolicy());

    public AdminCommandEvents(AccountSecurityService accounts) {
        this.accounts = accounts;
    }

    public synchronized SseEmitter subscribe(Jwt token) {
        if (subscribers.size() >= 32) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Event stream connection limit reached.");
        }
        var stream = new SseEmitter(TimeUnit.MINUTES.toMillis(5));
        stream.onCompletion(() -> subscribers.remove(stream));
        stream.onError(error -> subscribers.remove(stream));
        stream.onTimeout(stream::complete);
        send(stream, SseEmitter.event().comment("connected"));
        subscribers.put(stream, token);
        return stream;
    }

    public void changed(UUID commandId) {
        if (!subscribers.isEmpty()) {
            delivery.execute(() -> subscribers.forEach((stream, token) ->
                    sendIfAdmin(stream, token, SseEmitter.event().name("command-changed").data(commandId.toString()))));
        }
    }

    @Scheduled(fixedDelay = 20, timeUnit = TimeUnit.SECONDS)
    void heartbeat() {
        if (!subscribers.isEmpty()) {
            delivery.execute(() -> subscribers.forEach((stream, token) ->
                    sendIfAdmin(stream, token, SseEmitter.event().comment("heartbeat"))));
        }
    }

    /** An open stream outlives the request that was authorized, so the account is checked again before each write. */
    private void sendIfAdmin(SseEmitter stream, Jwt token, SseEmitter.SseEventBuilder event) {
        boolean admin;
        try {
            admin = token.getExpiresAt() != null && token.getExpiresAt().isAfter(Instant.now())
                    && accounts.currentAuthentication(token).getAuthorities().stream()
                            .anyMatch(authority -> SecurityConfiguration.ADMIN_AUTHORITY.equals(authority.getAuthority()));
        } catch (RuntimeException refused) {
            admin = false;
        }
        if (admin) {
            send(stream, event);
        } else {
            subscribers.remove(stream);
            stream.complete();
        }
    }

    private void send(SseEmitter stream, SseEmitter.SseEventBuilder event) {
        try {
            stream.send(event);
        } catch (IOException | IllegalStateException closed) {
            subscribers.remove(stream);
            stream.complete();
        }
    }

    @PreDestroy
    void stop() {
        subscribers.keySet().forEach(SseEmitter::complete);
        delivery.shutdownNow();
    }
}
