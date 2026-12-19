package com.berthline.payment.domain;

public enum PaymentStatus {
    INITIATED, PENDING, SUCCESS, FAILED, TIMED_OUT;

    public boolean isOpen() {
        return this == INITIATED || this == PENDING;
    }
}
