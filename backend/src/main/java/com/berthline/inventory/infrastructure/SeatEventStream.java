package com.berthline.inventory.infrastructure;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Browsers watching a run's seat map, on this server. Each gets a "seats-changed" event when seats of
 * the run change anywhere (the relay delivers events from every server through Redis); the page then
 * reloads the seat map. The event carries no seat data, so it cannot leak anyone's booking.
 */
@Component
public class SeatEventStream {

    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final int MAX_LISTENERS = 2_000;
    private static final Logger log = LoggerFactory.getLogger(SeatEventStream.class);

    private final Map<Long, Set<SseEmitter>> listeners = new ConcurrentHashMap<>();
    private final AtomicInteger count = new AtomicInteger();

    /** Empty when this server already serves its limit of listeners (the page then falls back to polling). */
    public java.util.Optional<SseEmitter> subscribe(long runId) {
        if (count.incrementAndGet() > MAX_LISTENERS) {
            count.decrementAndGet();
            return java.util.Optional.empty();
        }
        SseEmitter emitter = new SseEmitter(TIMEOUT.toMillis());
        listeners.computeIfAbsent(runId, id -> ConcurrentHashMap.newKeySet()).add(emitter);
        Runnable remove = () -> remove(runId, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        try {
            emitter.send(SseEmitter.event().name("subscribed").data(Map.of("runId", runId), MediaType.APPLICATION_JSON));
        } catch (IOException ex) {
            remove.run();
        }
        return java.util.Optional.of(emitter);
    }

    public void broadcast(long runId) {
        Set<SseEmitter> watching = listeners.get(runId);
        if (watching == null) {
            return;
        }
        for (SseEmitter emitter : watching) {
            try {
                emitter.send(SseEmitter.event().name("seats-changed").data(Map.of("runId", runId), MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException ex) {
                remove(runId, emitter); // the browser went away
            }
        }
    }

    /** A comment line every 25 s keeps idle connections open through proxies. */
    @Scheduled(fixedRate = 25_000)
    void heartbeat() {
        listeners.forEach((runId, watching) -> watching.forEach(emitter -> {
            try {
                emitter.send(SseEmitter.event().comment("keep-alive"));
            } catch (IOException | IllegalStateException ex) {
                remove(runId, emitter);
            }
        }));
    }

    private void remove(long runId, SseEmitter emitter) {
        Set<SseEmitter> watching = listeners.get(runId);
        if (watching != null && watching.remove(emitter)) {
            count.decrementAndGet();
            if (watching.isEmpty()) {
                listeners.remove(runId, watching);
            }
            log.debug("Seat-map listener for run {} closed", runId);
        }
    }
}
