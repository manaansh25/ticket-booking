package com.berthline.payment.application;

/** A refund row was created; once the transaction commits, the refund is paid out. */
record RefundQueued(long bookingId) {
}
