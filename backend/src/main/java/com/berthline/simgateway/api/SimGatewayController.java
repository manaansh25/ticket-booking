package com.berthline.simgateway.api;

import com.berthline.simgateway.application.SimGatewayService;
import com.berthline.simgateway.application.SimGatewayService.Checkout;
import com.berthline.simgateway.application.SimGatewayService.Outcome;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The simulated gateway's checkout, as the payer's browser uses it. The session id (a random UUID) is the
 * only access key, like a real hosted checkout link. SIMULATION: no card or bank details are ever asked for.
 */
@Tag(name = "Simulated payment gateway", description = "Stand-in for a real gateway: choose what the bank answers")
@SecurityRequirements // public, reached through the checkout link
@RestController
@RequestMapping("/api/v1/sim-gateway/sessions")
public class SimGatewayController {

    record OutcomeRequest(@NotNull Outcome outcome,
            @Min(1) @Max(5) Integer copies,
            @Min(0) @Max(10_000) Long delayMs,
            Boolean deliverCallback) {
    }

    private final SimGatewayService gateway;

    SimGatewayController(SimGatewayService gateway) {
        this.gateway = gateway;
    }

    @Operation(summary = "What the checkout page shows: amount, reference, status")
    @GetMapping("/{sessionId}")
    public Checkout checkout(@PathVariable UUID sessionId) {
        return gateway.checkout(sessionId);
    }

    @Operation(summary = "Choose the bank's answer (SUCCESS, FAILURE, PENDING, TIMEOUT); optionally duplicate, delay or lose the callback")
    @PostMapping("/{sessionId}/outcome")
    public Checkout outcome(@PathVariable UUID sessionId, @Valid @RequestBody OutcomeRequest r) {
        return gateway.complete(sessionId, r.outcome(), r.copies() == null ? 1 : r.copies(),
                r.delayMs() == null ? 0 : r.delayMs(), r.deliverCallback() == null || r.deliverCallback());
    }
}
