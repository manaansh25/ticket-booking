/**
 * Payments and refunds for bookings. Talks to the (simulated) gateway only through
 * {@link com.berthline.simgateway.SimGatewayApi} and its signed callbacks, and to bookings only through
 * {@link com.berthline.reservation.ReservationApi}. Lock order everywhere: booking, then payment.
 */
package com.berthline.payment;
