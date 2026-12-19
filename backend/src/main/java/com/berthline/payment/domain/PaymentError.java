package com.berthline.payment.domain;

import com.berthline.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum PaymentError implements ErrorCode {

    INVALID_SIGNATURE(HttpStatus.UNAUTHORIZED, "Callback signature not valid"),
    MALFORMED_CALLBACK(HttpStatus.BAD_REQUEST, "Callback not understood");

    private final HttpStatus status;
    private final String title;

    PaymentError(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String title() {
        return title;
    }
}
