package com.hethongdata.taichinh.service.admin;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class AdminCommandEvents {
    private final Set<SseEmitter> subscribers = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor delivery = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), new ThreadPoolExecutor.DiscardOldestPolicy());

    public synchronized SseEmitter subscribe() {
        if (subscribers.size() >= 32) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Event stream connection limit reached.");
        }
        var stream = new SseEmitter(TimeUnit.MINUTES.toMillis(5));
        stream.onCompletion(() -> subscribers.remove(stream));
        stream.onError(error -> subscribers.remove(stream));
        stream.onTimeout(stream::complete);
        send(stream, SseEmitter.event().comment("connected"));
        subscribers.add(stream);
        return stream;
    }

    public void changed(UUID commandId) {
        if (!subscribers.isEmpty()) {
            delivery.execute(() -> subscribers.forEach(stream ->
                    send(stream, SseEmitter.event().name("command-changed").data(commandId.toString()))));
        }
    }

    @Scheduled(fixedDelay = 20, timeUnit = TimeUnit.SECONDS)
    void heartbeat() {
        if (!subscribers.isEmpty()) {
            delivery.execute(() -> subscribers.forEach(stream -> send(stream, SseEmitter.event().comment("heartbeat"))));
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
        subscribers.forEach(SseEmitter::complete);
        delivery.shutdownNow();
    }
}
