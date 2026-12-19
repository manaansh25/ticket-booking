package com.berthline.railway.api;

import com.berthline.railway.api.RailwayDtos.CreateStationRequest;
import com.berthline.railway.api.RailwayDtos.StationResponse;
import com.berthline.railway.api.RailwayDtos.UpdateStationRequest;
import com.berthline.railway.application.StationAdminService;
import com.berthline.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

// Public class and methods on purpose: @PreAuthorize is applied through a proxy, and a
// test calls this class directly to prove the role check holds even without the URL rule.
@Tag(name = "Admin: stations")
@RestController
@RequestMapping("/api/v1/admin/stations")
@PreAuthorize("hasRole('ADMIN')")
public class StationAdminController {

    private final StationAdminService stations;

    StationAdminController(StationAdminService stations) {
        this.stations = stations;
    }

    @Operation(summary = "List stations, optionally filtered by code or name")
    @GetMapping
    public PageResponse<StationResponse> list(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(stations.list(query, active, page, size), StationResponse::from);
    }

    @Operation(summary = "Get one station")
    @GetMapping("/{id}")
    public StationResponse get(@PathVariable long id) {
        return StationResponse.from(stations.get(id));
    }

    @Operation(summary = "Create a station")
    @PostMapping
    public ResponseEntity<StationResponse> create(@Valid @RequestBody CreateStationRequest request) {
        StationResponse created = StationResponse.from(stations.create(
                request.code(), request.name(), request.state(), request.latitude(), request.longitude()));
        return ResponseEntity.created(URI.create("/api/v1/admin/stations/" + created.id())).body(created);
    }

    @Operation(summary = "Change a station; send the version you loaded")
    @PutMapping("/{id}")
    public StationResponse update(@PathVariable long id, @Valid @RequestBody UpdateStationRequest request) {
        return StationResponse.from(stations.update(id, request.version(), request.name(), request.state(),
                request.latitude(), request.longitude(), request.active()));
    }

    @Operation(summary = "Delete a station that no route uses; otherwise deactivate it")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        stations.delete(id);
    }
}
