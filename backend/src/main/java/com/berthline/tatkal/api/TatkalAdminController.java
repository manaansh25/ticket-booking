package com.berthline.tatkal.api;

import com.berthline.tatkal.TatkalApi.Policy;
import com.berthline.tatkal.application.TatkalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin: Tatkal", description = "Edit the simulated Tatkal rules")
@RestController
@RequestMapping("/api/v1/admin/tatkal-policies")
@PreAuthorize("hasRole('ADMIN')")
public class TatkalAdminController {

    private final TatkalService tatkal;

    TatkalAdminController(TatkalService tatkal) {
        this.tatkal = tatkal;
    }

    @Operation(summary = "Change a class group's Tatkal rules; send the version you loaded")
    @PutMapping("/{classGroup}")
    public Policy update(@PathVariable String classGroup, @Valid @RequestBody TatkalController.UpdatePolicyRequest r) {
        String group = classGroup.toUpperCase();
        return tatkal.update(new Policy(group, r.opensDaysBefore(), r.opensAt(), r.maxPassengers(), r.requiresVerifiedUser(),
                r.refundOnConfirmedCancel(), r.active(), r.version()), r.version());
    }
}
