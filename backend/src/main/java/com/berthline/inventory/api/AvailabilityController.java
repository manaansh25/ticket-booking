package com.berthline.inventory.api;

import com.berthline.inventory.application.AvailabilityService;
import com.berthline.inventory.application.AvailabilityService.Availability;
import com.berthline.inventory.application.AvailabilityService.CoachStrip;
import com.berthline.inventory.application.AvailabilityService.SeatMap;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Seat availability for a journey segment. Public and read-only. */
@Tag(name = "Availability", description = "Free seats for the part of the route you travel")
@SecurityRequirements // public: no bearer token needed
@RestController
@RequestMapping("/api/v1")
public class AvailabilityController {

    private static final String QUOTA = "^(GENERAL|TATKAL)$";

    private final AvailabilityService availability;

    AvailabilityController(AvailabilityService availability) {
        this.availability = availability;
    }

    @Operation(summary = "Class-wise availability for a train between two stations, by the date you board")
    @GetMapping("/availability")
    public Availability availability(
            @RequestParam @NotBlank @Size(max = 5) String train,
            @RequestParam @NotBlank @Size(max = 8) String from,
            @RequestParam @NotBlank @Size(max = 8) String to,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "GENERAL") @Pattern(regexp = QUOTA) String quota) {
        return availability.forJourney(train, from, to, date, quota);
    }

    @Operation(summary = "The coaches of a run in order, with free seats for the segment")
    @GetMapping("/runs/{runId}/coaches")
    public CoachStrip coaches(@PathVariable long runId,
            @RequestParam @NotBlank @Size(max = 8) String from,
            @RequestParam @NotBlank @Size(max = 8) String to,
            @RequestParam(defaultValue = "GENERAL") @Pattern(regexp = QUOTA) String quota,
            @RequestParam(required = false) @Size(max = 3) String travelClass) {
        return availability.coaches(runId, from, to, quota, travelClass);
    }

    @Operation(summary = "Live updates: a Server-Sent Events stream with a seats-changed event whenever seats of the run change")
    @GetMapping(path = "/runs/{runId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable long runId) {
        return availability.events(runId);
    }

    @Operation(summary = "One coach's seat map with each seat's state for the segment")
    @GetMapping("/runs/{runId}/coaches/{coachCode}/seat-map")
    public SeatMap seatMap(@PathVariable long runId, @PathVariable @Size(max = 5) String coachCode,
            @RequestParam @NotBlank @Size(max = 8) String from,
            @RequestParam @NotBlank @Size(max = 8) String to,
            @RequestParam(defaultValue = "GENERAL") @Pattern(regexp = QUOTA) String quota) {
        return availability.seatMap(runId, coachCode, from, to, quota);
    }
}
