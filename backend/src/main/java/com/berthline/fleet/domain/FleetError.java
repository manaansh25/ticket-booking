package com.berthline.fleet.domain;

import com.berthline.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum FleetError implements ErrorCode {

    LAYOUT_NOT_FOUND(HttpStatus.NOT_FOUND, "Coach layout not found"),
    LAYOUT_CODE_TAKEN(HttpStatus.CONFLICT, "Layout code already exists"),
    LAYOUT_NOT_EDITABLE(HttpStatus.CONFLICT, "Layout cannot be changed in its current state"),
    LAYOUT_INVALID(HttpStatus.BAD_REQUEST, "Layout is not valid"),
    LAYOUT_IN_USE(HttpStatus.CONFLICT, "Layout is used by a composition"),
    TRAIN_NOT_FOUND(HttpStatus.NOT_FOUND, "Train not found"),
    COMPOSITION_NOT_FOUND(HttpStatus.NOT_FOUND, "Composition not found"),
    COMPOSITION_NOT_EDITABLE(HttpStatus.CONFLICT, "Composition cannot be changed in its current state"),
    COMPOSITION_INVALID(HttpStatus.BAD_REQUEST, "Composition is not valid"),
    COMPOSITION_OVERLAPS_PUBLISHED(HttpStatus.CONFLICT, "Dates overlap another published composition"),
    COACH_NOT_FOUND(HttpStatus.NOT_FOUND, "Coach not found in this composition");

    private final HttpStatus status;
    private final String title;

    FleetError(HttpStatus status, String title) {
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
