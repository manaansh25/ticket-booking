package com.berthline.fleet.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** A seat plan for one kind of coach. Editable as a DRAFT; frozen once ACTIVE so coaches can use it. */
@Entity
@Table(name = "coach_layout")
public class CoachLayout {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false, length = 30)
    private String code;

    @Column(name = "travel_class", nullable = false, updatable = false, length = 3)
    private TravelClass travelClass;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "grid_rows", nullable = false)
    private short gridRows;

    @Column(name = "grid_cols", nullable = false)
    private short gridCols;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FleetStatus status;

    @OneToMany(mappedBy = "layout", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("seatNo")
    private List<LayoutSeat> seats = new ArrayList<>();

    @Version
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CoachLayout() {
    }

    public CoachLayout(String code, TravelClass travelClass, String name, int gridRows, int gridCols, Instant now) {
        this.code = code;
        this.travelClass = travelClass;
        this.name = name;
        this.gridRows = (short) gridRows;
        this.gridCols = (short) gridCols;
        this.status = FleetStatus.DRAFT;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void rename(String name, int gridRows, int gridCols, Instant now) {
        requireDraft();
        this.name = name;
        this.gridRows = (short) gridRows;
        this.gridCols = (short) gridCols;
        this.updatedAt = now;
    }

    /** The caller flushes between this and {@link #addSeats}: Hibernate inserts before it deletes. */
    public void clearSeats() {
        requireDraft();
        seats.clear();
    }

    public void addSeats(List<LayoutSeatDraft> drafts) {
        requireDraft();
        drafts.forEach(d -> seats.add(new LayoutSeat(this, d)));
    }

    public void activate(Instant now) {
        requireDraft();
        this.status = FleetStatus.ACTIVE;
        this.updatedAt = now;
    }

    public void retire(Instant now) {
        if (status != FleetStatus.ACTIVE) {
            throw new IllegalStateException("Only an active layout can be retired");
        }
        this.status = FleetStatus.RETIRED;
        this.updatedAt = now;
    }

    public List<LayoutSeatDraft> seatDrafts() {
        return seats.stream().map(LayoutSeat::toDraft).toList();
    }

    private void requireDraft() {
        if (status != FleetStatus.DRAFT) {
            throw new IllegalStateException("Only a draft layout can be changed");
        }
    }

    public Long getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public TravelClass getTravelClass() {
        return travelClass;
    }

    public String getName() {
        return name;
    }

    public int getGridRows() {
        return gridRows;
    }

    public int getGridCols() {
        return gridCols;
    }

    public FleetStatus getStatus() {
        return status;
    }

    public int getSeatCount() {
        return seats.size();
    }

    public int getVersion() {
        return version;
    }
}
