package com.berthline.railway.infrastructure.datameet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;

/**
 * The three files of the datameet/railways dataset, read as published (see data/README.md).
 * Only the fields the importer uses are mapped; everything else is ignored.
 */
public record DatameetDataset(List<Station> stations, List<Train> trains, List<Stop> stops,
        Map<String, String> sha256) {

    /** Coordinates come from the GeoJSON point: [longitude, latitude]; either may be missing. */
    public record Station(String code, String name, String state, Double latitude, Double longitude) {
    }

    public record Train(String number, String name, String type, Integer distance) {
    }

    /** One row of schedules.json. Times are "HH:MM:SS" or the text "None"; day starts at 1. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Stop(
            Long id,
            @JsonProperty("train_number") String trainNumber,
            @JsonProperty("station_code") String stationCode,
            String arrival,
            String departure,
            Integer day) {
    }

    // ---- raw GeoJSON shapes, used only while reading ----

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StationCollection(List<StationFeature> features) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StationFeature(Point geometry, StationProperties properties) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Point(String type, List<Double> coordinates) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StationProperties(String code, String name, String state) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TrainCollection(List<TrainFeature> features) {
    }

    /** The train's line geometry is large and unused, so it is not mapped. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TrainFeature(TrainProperties properties) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TrainProperties(String number, String name, String type, Integer distance) {
    }
}
