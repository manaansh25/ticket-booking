package com.berthline.railway.api;

import com.berthline.railway.application.RouteAdminService;
import com.berthline.railway.application.RouteView;
import com.berthline.railway.domain.StopDraft;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin: timetables", description = "Draft, publish and retire a train's route versions")
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class RouteAdminController {

    record CreateRouteRequest(
            @NotNull Set<DayOfWeek> runningDays,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo,
            Long copyFromRouteId) {
    }

    record StopRequest(
            @NotBlank @Size(max = 8) String stationCode,
            LocalTime arrivalTime,
            @Min(0) @Max(30) Integer arrivalDay,
            LocalTime departureTime,
            @Min(0) @Max(30) Integer departureDay,
            @NotNull @Min(0) @Max(10000) Integer distanceKm,
            Boolean boardingAllowed,
            Boolean deboardingAllowed) {

        StopDraft toDraft() {
            return new StopDraft(stationCode.strip().toUpperCase(Locale.ROOT), arrivalTime, arrivalDay,
                    departureTime, departureDay, distanceKm,
                    boardingAllowed == null || boardingAllowed, deboardingAllowed == null || deboardingAllowed);
        }
    }

    /** Replaces the whole draft: schedule and every stop, in order. */
    record UpdateRouteRequest(
            @NotNull Set<DayOfWeek> runningDays,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo,
            @NotNull @Size(max = 300) List<@Valid @NotNull StopRequest> stops,
            @NotNull Integer version) {
    }

    record VersionRequest(@NotNull Integer version) {
    }

    private final RouteAdminService routes;

    RouteAdminController(RouteAdminService routes) {
        this.routes = routes;
    }

    @Operation(summary = "List a train's timetable versions, newest first")
    @GetMapping("/trains/{trainId}/routes")
    public List<RouteView.Summary> list(@PathVariable long trainId) {
        return routes.listForTrain(trainId);
    }

    @Operation(summary = "Start a new draft timetable, optionally copied from an existing one")
    @PostMapping("/trains/{trainId}/routes")
    public ResponseEntity<RouteView> create(@PathVariable long trainId, @Valid @RequestBody CreateRouteRequest request) {
        RouteView created = routes.createDraft(trainId, request.runningDays(), request.effectiveFrom(),
                request.effectiveTo(), request.copyFromRouteId());
        return ResponseEntity.created(URI.create("/api/v1/admin/routes/" + created.id())).body(created);
    }

    @Operation(summary = "Get a timetable with its stops and anything blocking publication")
    @GetMapping("/routes/{id}")
    public RouteView get(@PathVariable long id) {
        return routes.get(id);
    }

    @Operation(summary = "Replace a draft's schedule and stops")
    @PutMapping("/routes/{id}")
    public RouteView update(@PathVariable long id, @Valid @RequestBody UpdateRouteRequest request) {
        return routes.saveDraft(id, request.version(), request.runningDays(), request.effectiveFrom(),
                request.effectiveTo(), request.stops().stream().map(StopRequest::toDraft).toList());
    }

    @Operation(summary = "Publish a valid draft")
    @PostMapping("/routes/{id}/publish")
    public RouteView publish(@PathVariable long id, @Valid @RequestBody VersionRequest request) {
        return routes.publish(id, request.version());
    }

    @Operation(summary = "Retire a published timetable")
    @PostMapping("/routes/{id}/retire")
    public RouteView retire(@PathVariable long id, @Valid @RequestBody VersionRequest request) {
        return routes.retire(id, request.version());
    }

    @Operation(summary = "Delete a draft")
    @DeleteMapping("/routes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        routes.deleteDraft(id);
    }
}
