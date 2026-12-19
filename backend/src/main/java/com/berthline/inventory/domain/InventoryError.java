package com.berthline.inventory.domain;

import com.berthline.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum InventoryError implements ErrorCode {

    RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "Train run not found"),
    JOURNEY_NOT_FOUND(HttpStatus.NOT_FOUND, "No such journey"),
    COACH_NOT_FOUND(HttpStatus.NOT_FOUND, "Coach not found on this run"),
    INVALID_RANGE(HttpStatus.BAD_REQUEST, "Date range is not valid"),
    TOO_MANY_LISTENERS(HttpStatus.SERVICE_UNAVAILABLE, "Live updates unavailable");

    private final HttpStatus status;
    private final String title;

    InventoryError(HttpStatus status, String title) {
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
