package com.berthline.fare.domain;

import com.berthline.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum FareError implements ErrorCode {

    FARE_NOT_CONFIGURED(HttpStatus.UNPROCESSABLE_ENTITY, "No fare is configured for this journey"),
    RULE_SET_NOT_FOUND(HttpStatus.NOT_FOUND, "Fare rule set not found");

    private final HttpStatus status;
    private final String title;

    FareError(HttpStatus status, String title) {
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
