package com.berthline.tatkal.domain;

import com.berthline.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum TatkalError implements ErrorCode {

    POLICY_NOT_FOUND(HttpStatus.NOT_FOUND, "Tatkal policy not found");

    private final HttpStatus status;
    private final String title;

    TatkalError(HttpStatus status, String title) {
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
