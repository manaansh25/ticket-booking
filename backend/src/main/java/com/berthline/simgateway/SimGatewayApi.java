package com.berthline.simgateway;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The SIMULATED payment gateway, as a merchant (our payment module) talks to it. It stands in for an
 * external company: it answers callbacks asynchronously over HTTP, signs them, and can be told to send
 * them late, twice, or never. No real money is involved.
 */
public interface SimGatewayApi {

    enum Status { CREATED, PENDING, SUCCESS, FAILED, TIMED_OUT }

    /** Opens a checkout session for a merchant reference; outcomes are reported to {@code callbackUrl}. */
    UUID createSession(String merchantRef, BigDecimal amount, String callbackUrl);

    /** The session's status as the gateway sees it (used to reconcile when callbacks went missing). */
    Status status(UUID sessionId);

    /** Pays money back for a successful session; returns the gateway's refund id. */
    UUID refund(UUID sessionId, String merchantRefundRef, BigDecimal amount);
}
