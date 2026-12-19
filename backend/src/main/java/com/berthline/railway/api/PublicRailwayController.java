package com.berthline.railway.api;

import com.berthline.railway.application.TrainSearchService;
import com.berthline.railway.application.TrainSearchService.SearchResult;
import com.berthline.railway.application.TrainSearchService.SortBy;
import com.berthline.railway.application.TrainSearchService.StationSuggestion;
import com.berthline.railway.application.TrainSearchService.TrainDetails;
import com.berthline.railway.domain.TrainCategory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only railway information for everyone, signed in or not. */
@Tag(name = "Trains and stations", description = "Public search over published timetables")
@SecurityRequirements // public: no bearer token needed
@RestController
@RequestMapping("/api/v1")
public class PublicRailwayController {

    private final TrainSearchService search;

    PublicRailwayController(TrainSearchService search) {
        this.search = search;
    }

    @Operation(summary = "Suggest stations by code or name, for autocomplete")
    @GetMapping("/stations")
    public List<StationSuggestion> stations(
            @RequestParam @NotBlank @Size(min = 2, max = 50) String query,
            @RequestParam(defaultValue = "10") @Min(1) @Max(20) int limit) {
        return search.suggestStations(query, limit);
    }

    @Operation(summary = "Trains from one station to another, departing on a date (station local time)")
    @GetMapping("/search/trains")
    public SearchResult searchTrains(
            @RequestParam @NotBlank @Size(max = 8) String from,
            @RequestParam @NotBlank @Size(max = 8) String to,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Set<TrainCategory> categories,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime departAfter,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime departBefore,
            @RequestParam(defaultValue = "DEPARTURE") SortBy sort) {
        return search.search(from, to, date, categories, departAfter, departBefore, sort);
    }

    @Operation(summary = "A train and its timetable in force on a date (default today)")
    @GetMapping("/trains/{number}")
    public TrainDetails train(@PathVariable String number,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return search.details(number, date);
    }
}
