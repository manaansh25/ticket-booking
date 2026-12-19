package com.berthline.fleet.application;

import com.berthline.fleet.domain.CoachLayout;
import com.berthline.fleet.domain.FleetError;
import com.berthline.fleet.domain.FleetStatus;
import com.berthline.fleet.domain.LayoutRules;
import com.berthline.fleet.domain.LayoutSeatDraft;
import com.berthline.fleet.domain.LayoutTemplate;
import com.berthline.fleet.domain.TravelClass;
import com.berthline.fleet.infrastructure.CoachLayoutRepository;
import com.berthline.fleet.infrastructure.CompositionRepository;
import com.berthline.shared.audit.AuditService;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Layouts: DRAFT (edit seats freely) -> ACTIVE (frozen, usable in compositions) -> RETIRED (no new use). */
@Service
public class LayoutAdminService {

    /** A layout's state for the audit trail. */
    record LayoutSnapshot(Long id, String code, String name, TravelClass travelClass, int gridRows, int gridCols,
            FleetStatus status, int version, List<LayoutSeatDraft> seats) {

        static LayoutSnapshot of(CoachLayout l) {
            return new LayoutSnapshot(l.getId(), l.getCode(), l.getName(), l.getTravelClass(), l.getGridRows(),
                    l.getGridCols(), l.getStatus(), l.getVersion(), l.seatDrafts());
        }
    }

    private final CoachLayoutRepository layouts;
    private final CompositionRepository compositions;
    private final AuditService audit;
    private final Clock clock;

    LayoutAdminService(CoachLayoutRepository layouts, CompositionRepository compositions, AuditService audit, Clock clock) {
        this.layouts = layouts;
        this.compositions = compositions;
        this.audit = audit;
        this.clock = clock;
    }

    /** Starts a draft, either empty (class and grid given) or filled from a template. */
    @Transactional
    public LayoutView create(String code, String name, LayoutTemplate template, TravelClass travelClass,
            Integer gridRows, Integer gridCols) {
        String normalised = code.strip().toUpperCase(Locale.ROOT);
        if (template == null && (travelClass == null || gridRows == null || gridCols == null)) {
            throw new ApiException(CommonError.VALIDATION_FAILED,
                    "Choose a template, or give the travel class and grid size for an empty layout.");
        }
        if (layouts.existsByCode(normalised)) {
            throw codeTaken(normalised);
        }
        CoachLayout layout = template == null
                ? new CoachLayout(normalised, travelClass, name.strip(), gridRows, gridCols, clock.instant())
                : new CoachLayout(normalised, template.travelClass(), name.strip(), template.gridRows(),
                        template.gridCols(), clock.instant());
        if (template != null) {
            layout.addSeats(template.seats());
        }
        try {
            layouts.saveAndFlush(layout);
        } catch (DataIntegrityViolationException ex) {
            throw codeTaken(normalised);
        }
        audit.record("LAYOUT_CREATED", "LAYOUT", layout.getId(), null, LayoutSnapshot.of(layout));
        return view(layout);
    }

    @Transactional
    public LayoutView update(long id, int expectedVersion, String name, int gridRows, int gridCols,
            List<LayoutSeatDraft> seats) {
        CoachLayout layout = loadForChange(id, expectedVersion, FleetStatus.DRAFT);
        LayoutSnapshot before = LayoutSnapshot.of(layout);
        layout.rename(name.strip(), gridRows, gridCols, clock.instant());
        layout.clearSeats();
        layouts.flush(); // delete old seats before inserting new ones (unique seat number per layout)
        layout.addSeats(seats);
        try {
            layouts.flush();
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(FleetError.LAYOUT_INVALID,
                    "Two seats share a number or a grid position, or a seat is not allowed to be an RAC berth.");
        }
        audit.record("LAYOUT_UPDATED", "LAYOUT", id, before, LayoutSnapshot.of(layout));
        return view(layout);
    }

    @Transactional
    public LayoutView activate(long id, int expectedVersion) {
        CoachLayout layout = loadForChange(id, expectedVersion, FleetStatus.DRAFT);
        List<String> issues = issues(layout);
        if (!issues.isEmpty()) {
            throw new ApiException(FleetError.LAYOUT_INVALID, "Fix these problems before activating.",
                    Map.of("issues", issues));
        }
        LayoutSnapshot before = LayoutSnapshot.of(layout);
        layout.activate(clock.instant());
        layouts.flush();
        audit.record("LAYOUT_ACTIVATED", "LAYOUT", id, before, LayoutSnapshot.of(layout));
        return view(layout);
    }

    @Transactional
    public LayoutView retire(long id, int expectedVersion) {
        CoachLayout layout = loadForChange(id, expectedVersion, FleetStatus.ACTIVE);
        LayoutSnapshot before = LayoutSnapshot.of(layout);
        layout.retire(clock.instant());
        layouts.flush();
        audit.record("LAYOUT_RETIRED", "LAYOUT", id, before, LayoutSnapshot.of(layout));
        return view(layout);
    }

    @Transactional
    public void delete(long id) {
        CoachLayout layout = load(id);
        if (layout.getStatus() != FleetStatus.DRAFT || compositions.layoutInUse(id)) {
            throw new ApiException(FleetError.LAYOUT_IN_USE,
                    "Only an unused draft can be deleted. Retire an active layout instead.");
        }
        LayoutSnapshot before = LayoutSnapshot.of(layout);
        layouts.delete(layout);
        layouts.flush();
        audit.record("LAYOUT_DELETED", "LAYOUT", id, before, null);
    }

    @Transactional(readOnly = true)
    public LayoutView get(long id) {
        return view(load(id));
    }

    @Transactional(readOnly = true)
    public List<LayoutView.Summary> list(TravelClass travelClass, FleetStatus status) {
        return layouts.search(travelClass, status).stream().map(LayoutView.Summary::of).toList();
    }

    private LayoutView view(CoachLayout layout) {
        return LayoutView.of(layout, layout.getStatus() == FleetStatus.DRAFT ? issues(layout) : List.of());
    }

    private static List<String> issues(CoachLayout layout) {
        return LayoutRules.check(layout.getTravelClass(), layout.getGridRows(), layout.getGridCols(), layout.seatDrafts());
    }

    private CoachLayout loadForChange(long id, int expectedVersion, FleetStatus required) {
        CoachLayout layout = load(id);
        if (layout.getVersion() != expectedVersion) {
            throw new ApiException(CommonError.CONFLICT, "This record was changed by someone else. Reload it and try again.");
        }
        if (layout.getStatus() != required) {
            throw new ApiException(FleetError.LAYOUT_NOT_EDITABLE, "This layout is " + layout.getStatus().name().toLowerCase()
                    + "; the action needs it to be " + required.name().toLowerCase() + ".");
        }
        return layout;
    }

    private CoachLayout load(long id) {
        return layouts.findWithSeats(id)
                .orElseThrow(() -> new ApiException(FleetError.LAYOUT_NOT_FOUND, "No layout with this id."));
    }

    private static ApiException codeTaken(String code) {
        return new ApiException(FleetError.LAYOUT_CODE_TAKEN, "A layout with code " + code + " already exists.");
    }
}
