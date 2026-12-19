package com.berthline.payment.api;

import com.berthline.payment.application.PaymentService;
import com.berthline.payment.application.PaymentView;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import com.berthline.simgateway.CallbackSignature;

@Tag(name = "Payments", description = "Pay for a held booking (SIMULATED gateway, no real money)")
@RestController
public class PaymentController {

    private final PaymentService payments;

    PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @Operation(summary = "Start paying for a held booking: extends the hold once and opens a checkout session")
    @PostMapping("/api/v1/bookings/{ref}/payments")
    public ResponseEntity<?> initiate(@AuthenticationPrincipal Jwt jwt, @PathVariable String ref,
            @Parameter(description = "Unique per attempt; a retry with the same key returns the same payment")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        PaymentService.InitiateResult result = payments.initiate(userId(jwt), parse(ref), idempotencyKey);
        if (result.replay() != null) {
            return ResponseEntity.status(result.replay().status()).contentType(MediaType.APPLICATION_JSON)
                    .header("Idempotent-Replayed", "true").body(result.replay().body());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result.payment());
    }

    @Operation(summary = "Payments and refunds of one of my bookings")
    @GetMapping("/api/v1/bookings/{ref}/payments")
    public PaymentView.History history(@AuthenticationPrincipal Jwt jwt, @PathVariable String ref) {
        return payments.history(userId(jwt), parse(ref));
    }

    @Operation(summary = "Refunds of one of my bookings (late payments and cancellations)")
    @GetMapping("/api/v1/bookings/{ref}/refunds")
    public java.util.List<PaymentView.RefundView> refunds(@AuthenticationPrincipal Jwt jwt, @PathVariable String ref) {
        return payments.history(userId(jwt), parse(ref)).refunds();
    }

    @Operation(summary = "Gateway callback (server to server): signed with HMAC-SHA256, duplicates ignored")
    @SecurityRequirements
    @PostMapping(value = "/api/v1/payments/callback", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, String> callback(@RequestBody String body,
            @RequestHeader(value = CallbackSignature.TIMESTAMP_HEADER, required = false) String timestamp,
            @RequestHeader(value = CallbackSignature.SIGNATURE_HEADER, required = false) String signature) {
        return Map.of("result", payments.handleCallback(body, timestamp, signature));
    }

    private static long userId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }

    private static UUID parse(String ref) {
        try {
            return UUID.fromString(ref);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(CommonError.NOT_FOUND, "No such booking.");
        }
    }
}
