package com.berthline.fleet.api;

import com.berthline.fleet.application.LayoutAdminService;
import com.berthline.fleet.application.LayoutView;
import com.berthline.fleet.domain.BerthType;
import com.berthline.fleet.domain.FleetStatus;
import com.berthline.fleet.domain.LayoutSeatDraft;
import com.berthline.fleet.domain.LayoutTemplate;
import com.berthline.fleet.domain.TravelClass;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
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

@Tag(name = "Admin: coach layouts", description = "Seat plans that coaches are built from")
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class LayoutAdminController {

    record TemplateInfo(LayoutTemplate code, TravelClass travelClass, String description, int seats) {
    }

    /** Either {@code template}, or {@code travelClass} with a grid size for an empty draft. */
    record CreateLayoutRequest(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9-]{1,29}$", message = "must be 2 to 30 letters, digits or dashes") String code,
            @NotBlank @Size(max = 100) String name,
            LayoutTemplate template,
            TravelClass travelClass,
            @Min(1) @Max(12) Integer gridRows,
            @Min(1) @Max(60) Integer gridCols) {
    }

    record SeatRequest(
            @NotNull @Min(1) @Max(200) Integer seatNo,
            @NotNull BerthType berthType,
            @Min(1) @Max(100) Integer bayNo,
            @Size(max = 4) String cabinCode,
            @NotNull @Min(0) @Max(11) Integer gridRow,
            @NotNull @Min(0) @Max(59) Integer gridCol,
            Boolean racCapable) {

        LayoutSeatDraft toDraft() {
            return new LayoutSeatDraft(seatNo, berthType, bayNo, cabinCode, gridRow, gridCol, Boolean.TRUE.equals(racCapable));
        }
    }

    /** Replaces the whole draft: name, grid and every seat. */
    record UpdateLayoutRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull @Min(1) @Max(12) Integer gridRows,
            @NotNull @Min(1) @Max(60) Integer gridCols,
            @NotNull @Size(max = 200) List<@Valid @NotNull SeatRequest> seats,
            @NotNull Integer version) {
    }

    record VersionRequest(@NotNull Integer version) {
    }

    private final LayoutAdminService layouts;

    LayoutAdminController(LayoutAdminService layouts) {
        this.layouts = layouts;
    }

    @Operation(summary = "Standard layouts that a new layout can start from")
    @GetMapping("/layout-templates")
    public List<TemplateInfo> templates() {
        return Arrays.stream(LayoutTemplate.values())
                .map(t -> new TemplateInfo(t, t.travelClass(), t.description(), t.seats().size())).toList();
    }

    @Operation(summary = "List layouts, optionally by class and status")
    @GetMapping("/layouts")
    public List<LayoutView.Summary> list(@RequestParam(required = false) TravelClass travelClass,
            @RequestParam(required = false) FleetStatus status) {
        return layouts.list(travelClass, status);
    }

    @Operation(summary = "Create a draft layout from a template or empty")
    @PostMapping("/layouts")
    public ResponseEntity<LayoutView> create(@Valid @RequestBody CreateLayoutRequest request) {
        LayoutView created = layouts.create(request.code(), request.name(), request.template(), request.travelClass(),
                request.gridRows(), request.gridCols());
        return ResponseEntity.created(URI.create("/api/v1/admin/layouts/" + created.id())).body(created);
    }

    @Operation(summary = "Get a layout with its seats and anything blocking activation")
    @GetMapping("/layouts/{id}")
    public LayoutView get(@PathVariable long id) {
        return layouts.get(id);
    }

    @Operation(summary = "Replace a draft layout's name, grid and seats")
    @PutMapping("/layouts/{id}")
    public LayoutView update(@PathVariable long id, @Valid @RequestBody UpdateLayoutRequest request) {
        return layouts.update(id, request.version(), request.name(), request.gridRows(), request.gridCols(),
                request.seats().stream().map(SeatRequest::toDraft).toList());
    }

    @Operation(summary = "Activate a valid draft; it can then be used and no longer changed")
    @PostMapping("/layouts/{id}/activate")
    public LayoutView activate(@PathVariable long id, @Valid @RequestBody VersionRequest request) {
        return layouts.activate(id, request.version());
    }

    @Operation(summary = "Retire an active layout so new compositions cannot use it")
    @PostMapping("/layouts/{id}/retire")
    public LayoutView retire(@PathVariable long id, @Valid @RequestBody VersionRequest request) {
        return layouts.retire(id, request.version());
    }

    @Operation(summary = "Delete an unused draft layout")
    @DeleteMapping("/layouts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        layouts.delete(id);
    }
}
