package com.berthline.fleet.api;

import com.berthline.fleet.application.CompositionAdminService;
import com.berthline.fleet.application.CompositionAdminService.CoachRequest;
import com.berthline.fleet.application.CompositionAdminService.QuotaAssignment;
import com.berthline.fleet.application.CompositionView;
import com.berthline.fleet.application.StandardCompositionService;
import com.berthline.fleet.domain.Quota;
import com.berthline.fleet.infrastructure.CompositionSeatStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.LocalDate;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin: train compositions", description = "Which coaches a train runs with, and seat quotas")
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class CompositionAdminController {

    record CreateCompositionRequest(@NotNull LocalDate effectiveFrom, LocalDate effectiveTo, Long copyFromCompositionId) {
    }

    record CoachEntry(@NotBlank @Size(max = 5) String coachCode, @NotNull Long layoutId) {
    }

    /** The full coach list in running order, replacing the current one. */
    record ReplaceCoachesRequest(
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo,
            @NotNull @Size(max = 30) List<@Valid @NotNull CoachEntry> coaches,
            @NotNull Integer version) {
    }

    record AssignmentEntry(
            @NotBlank @Size(max = 5) String coachCode,
            @NotNull @Min(1) @Max(200) Integer fromSeat,
            @NotNull @Min(1) @Max(200) Integer toSeat,
            @NotNull Quota quota,
            Boolean racBerth) {
    }

    record AssignQuotasRequest(@NotNull @Size(min = 1, max = 200) List<@Valid @NotNull AssignmentEntry> assignments,
            @NotNull Integer version) {
    }

    record VersionRequest(@NotNull Integer version) {
    }

    record StandardRequest(@NotNull LocalDate effectiveFrom) {
    }

    private final CompositionAdminService compositions;
    private final StandardCompositionService standard;

    CompositionAdminController(CompositionAdminService compositions, StandardCompositionService standard) {
        this.compositions = compositions;
        this.standard = standard;
    }

    @Operation(summary = "Give every reserved train without a composition a simulated standard one (published)")
    @PostMapping("/compositions/standard")
    public StandardCompositionService.Result createStandard(@Valid @RequestBody StandardRequest request) {
        return standard.createMissing(request.effectiveFrom());
    }

    @Operation(summary = "List a train's compositions, newest first")
    @GetMapping("/trains/{trainId}/compositions")
    public List<CompositionView.Summary> list(@PathVariable long trainId) {
        return compositions.listForTrain(trainId);
    }

    @Operation(summary = "Start a draft composition, optionally copied (with quotas) from another")
    @PostMapping("/trains/{trainId}/compositions")
    public ResponseEntity<CompositionView> create(@PathVariable long trainId,
            @Valid @RequestBody CreateCompositionRequest request) {
        CompositionView created = compositions.createDraft(trainId, request.effectiveFrom(), request.effectiveTo(),
                request.copyFromCompositionId());
        return ResponseEntity.created(URI.create("/api/v1/admin/compositions/" + created.id())).body(created);
    }

    @Operation(summary = "Get a composition with seat counts per coach and class")
    @GetMapping("/compositions/{id}")
    public CompositionView get(@PathVariable long id) {
        return compositions.get(id);
    }

    @Operation(summary = "Replace a draft's coaches; seats are rebuilt with general quota")
    @PutMapping("/compositions/{id}/coaches")
    public CompositionView replaceCoaches(@PathVariable long id, @Valid @RequestBody ReplaceCoachesRequest request) {
        return compositions.replaceCoaches(id, request.version(), request.effectiveFrom(), request.effectiveTo(),
                request.coaches().stream().map(c -> new CoachRequest(c.coachCode(), c.layoutId())).toList());
    }

    @Operation(summary = "Set quota and RAC berths for seat ranges of a draft")
    @PutMapping("/compositions/{id}/seat-quotas")
    public CompositionView assignQuotas(@PathVariable long id, @Valid @RequestBody AssignQuotasRequest request) {
        return compositions.assignQuotas(id, request.version(), request.assignments().stream()
                .map(a -> new QuotaAssignment(a.coachCode().strip().toUpperCase(), a.fromSeat(), a.toSeat(), a.quota(),
                        Boolean.TRUE.equals(a.racBerth())))
                .toList());
    }

    @Operation(summary = "The seats of one coach, with layout position, quota and RAC flag")
    @GetMapping("/compositions/{id}/coaches/{coachCode}/seats")
    public List<CompositionSeatStore.Seat> seats(@PathVariable long id, @PathVariable String coachCode) {
        return compositions.coachSeats(id, coachCode);
    }

    @Operation(summary = "Publish a draft")
    @PostMapping("/compositions/{id}/publish")
    public CompositionView publish(@PathVariable long id, @Valid @RequestBody VersionRequest request) {
        return compositions.publish(id, request.version());
    }

    @Operation(summary = "Retire a published composition")
    @PostMapping("/compositions/{id}/retire")
    public CompositionView retire(@PathVariable long id, @Valid @RequestBody VersionRequest request) {
        return compositions.retire(id, request.version());
    }

    @Operation(summary = "Delete a draft composition")
    @DeleteMapping("/compositions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        compositions.deleteDraft(id);
    }
}
