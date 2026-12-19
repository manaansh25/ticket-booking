package com.berthline.railway.api;

import com.berthline.railway.api.RailwayDtos.CreateTrainRequest;
import com.berthline.railway.api.RailwayDtos.TrainResponse;
import com.berthline.railway.api.RailwayDtos.UpdateTrainRequest;
import com.berthline.railway.application.TrainAdminService;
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

@Tag(name = "Admin: trains")
@RestController
@RequestMapping("/api/v1/admin/trains")
@PreAuthorize("hasRole('ADMIN')")
public class TrainAdminController {

    private final TrainAdminService trains;

    TrainAdminController(TrainAdminService trains) {
        this.trains = trains;
    }

    @Operation(summary = "List trains, optionally filtered by number or name")
    @GetMapping
    public PageResponse<TrainResponse> list(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(trains.list(query, active, page, size), TrainResponse::from);
    }

    @Operation(summary = "Get one train")
    @GetMapping("/{id}")
    public TrainResponse get(@PathVariable long id) {
        return TrainResponse.from(trains.get(id));
    }

    @Operation(summary = "Create a train")
    @PostMapping
    public ResponseEntity<TrainResponse> create(@Valid @RequestBody CreateTrainRequest request) {
        TrainResponse created = TrainResponse.from(trains.create(request.number(), request.name(), request.category()));
        return ResponseEntity.created(URI.create("/api/v1/admin/trains/" + created.id())).body(created);
    }

    @Operation(summary = "Change a train; send the version you loaded")
    @PutMapping("/{id}")
    public TrainResponse update(@PathVariable long id, @Valid @RequestBody UpdateTrainRequest request) {
        return TrainResponse.from(trains.update(id, request.version(), request.name(), request.category(), request.active()));
    }

    @Operation(summary = "Delete a train that has no route versions; otherwise deactivate it")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        trains.delete(id);
    }
}
