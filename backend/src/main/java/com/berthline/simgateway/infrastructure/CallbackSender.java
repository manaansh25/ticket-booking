package com.berthline.simgateway.infrastructure;

import com.berthline.simgateway.CallbackSignature;
import com.berthline.simgateway.application.GatewayProperties;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

/** Delivers signed callbacks over HTTP, in the background and optionally late, like a real gateway. */
@Component
public class CallbackSender {

    private static final Logger log = LoggerFactory.getLogger(CallbackSender.class);

    private final ScheduledExecutorService executor = Executors.newScheduledThreadPool(2);
    private final RestClient http = RestClient.create();
    private final GatewayProperties properties;
    private final JsonMapper json;
    private final Clock clock;

    CallbackSender(GatewayProperties properties, JsonMapper json, Clock clock) {
        this.properties = properties;
        this.json = json;
        this.clock = clock;
    }

    /** Sends the same event {@code copies} times (duplicates keep the same event id), after {@code delayMs}. */
    public void send(String url, Map<String, Object> event, int copies, long delayMs) {
        String body = json.writeValueAsString(event);
        for (int i = 0; i < copies; i++) {
            executor.schedule(() -> post(url, body), delayMs + i * 20L, TimeUnit.MILLISECONDS);
        }
    }

    private void post(String url, String body) {
        long timestamp = clock.instant().getEpochSecond();
        try {
            http.post().uri(url).contentType(MediaType.APPLICATION_JSON)
                    .header(CallbackSignature.TIMESTAMP_HEADER, String.valueOf(timestamp))
                    .header(CallbackSignature.SIGNATURE_HEADER, CallbackSignature.sign(properties.secret(), timestamp, body))
                    .body(body).retrieve().toBodilessEntity();
        } catch (RestClientException ex) {
            // A real gateway would retry; ours just logs. The merchant's reconciler catches up.
            log.warn("Simulated gateway could not deliver a callback to {}: {}", url, ex.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
