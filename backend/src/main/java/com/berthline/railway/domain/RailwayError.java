package com.berthline.railway.domain;

import com.berthline.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum RailwayError implements ErrorCode {

    STATION_NOT_FOUND(HttpStatus.NOT_FOUND, "Station not found"),
    STATION_CODE_TAKEN(HttpStatus.CONFLICT, "Station code already exists"),
    STATION_IN_USE(HttpStatus.CONFLICT, "Station is used by a route"),
    TRAIN_NOT_FOUND(HttpStatus.NOT_FOUND, "Train not found"),
    TRAIN_NUMBER_TAKEN(HttpStatus.CONFLICT, "Train number already exists"),
    TRAIN_IN_USE(HttpStatus.CONFLICT, "Train has route versions"),
    TRAIN_INACTIVE(HttpStatus.CONFLICT, "Train is inactive"),
    ROUTE_NOT_FOUND(HttpStatus.NOT_FOUND, "Timetable not found"),
    ROUTE_NOT_EDITABLE(HttpStatus.CONFLICT, "Timetable cannot be changed in its current state"),
    ROUTE_INVALID(HttpStatus.BAD_REQUEST, "Timetable is not valid"),
    ROUTE_OVERLAPS_PUBLISHED(HttpStatus.CONFLICT, "Dates overlap another published timetable"),
    UNKNOWN_STATION(HttpStatus.BAD_REQUEST, "Unknown station code"),
    IMPORT_FILES_MISSING(HttpStatus.CONFLICT, "Dataset files not found"),
    DATASET_NOT_RECOGNISED(HttpStatus.CONFLICT, "Dataset files are not the supported version"),
    IMPORT_NOT_FOUND(HttpStatus.NOT_FOUND, "Import not found"),
    IMPORT_NOT_APPLICABLE(HttpStatus.CONFLICT, "Import cannot be applied in its current state"),
    IMPORT_FILES_CHANGED(HttpStatus.CONFLICT, "Dataset files changed since validation"),
    SEARCH_INVALID(HttpStatus.BAD_REQUEST, "Search is not valid");

    private final HttpStatus status;
    private final String title;

    RailwayError(HttpStatus status, String title) {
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
