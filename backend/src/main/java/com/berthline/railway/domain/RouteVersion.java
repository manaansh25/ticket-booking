package com.berthline.railway.domain;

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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** One version of a train's timetable. Only a DRAFT may change; see {@link RouteStatus}. */
@Entity
@Table(name = "route_version")
public class RouteVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "train_id", nullable = false, updatable = false)
    private Long trainId;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RouteStatus status;

    @Column(name = "running_days", nullable = false)
    private short runningDays;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(name = "source_id")
    private Long sourceId;

    @Column(name = "distances_estimated", nullable = false)
    private boolean distancesEstimated;

    @Column(name = "running_days_assumed", nullable = false)
    private boolean runningDaysAssumed;

    @OneToMany(mappedBy = "routeVersion", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("seq")
    private List<RouteStop> stops = new ArrayList<>();

    @Version
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RouteVersion() {
    }

    public RouteVersion(Long trainId, int versionNo, short runningDays, LocalDate effectiveFrom,
            LocalDate effectiveTo, Instant now) {
        this.trainId = trainId;
        this.versionNo = versionNo;
        this.status = RouteStatus.DRAFT;
        this.runningDays = runningDays;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void changeSchedule(short runningDays, LocalDate effectiveFrom, LocalDate effectiveTo, Instant now) {
        requireDraft();
        this.runningDays = runningDays;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        // An administrator who sets the days has replaced any assumption made by an import.
        this.runningDaysAssumed = false;
        this.updatedAt = now;
    }

    /**
     * Removes all stops. The caller must flush before {@link #addStops}: Hibernate inserts before
     * it deletes, which would otherwise clash with the unique (version, seq) constraint.
     */
    public void clearStops(Instant now) {
        requireDraft();
        stops.clear();
        this.updatedAt = now;
    }

    public void addStops(List<StopDraft> drafts, Map<String, Station> stationsByCode, boolean distancesEstimated) {
        requireDraft();
        for (StopDraft draft : drafts) {
            stops.add(new RouteStop(this, (short) stops.size(), stationsByCode.get(draft.stationCode()), draft));
        }
        this.distancesEstimated = distancesEstimated;
    }

    public void publish(Instant now) {
        requireDraft();
        this.status = RouteStatus.PUBLISHED;
        this.updatedAt = now;
    }

    public void retire(Instant now) {
        if (status != RouteStatus.PUBLISHED) {
            throw new IllegalStateException("Only a published timetable can be retired");
        }
        this.status = RouteStatus.RETIRED;
        this.updatedAt = now;
    }

    public List<StopDraft> stopDrafts() {
        return stops.stream().map(RouteStop::toDraft).toList();
    }

    private void requireDraft() {
        if (status != RouteStatus.DRAFT) {
            throw new IllegalStateException("Only a draft timetable can be changed");
        }
    }

    public Long getId() {
        return id;
    }

    public Long getTrainId() {
        return trainId;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public RouteStatus getStatus() {
        return status;
    }

    public short getRunningDays() {
        return runningDays;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public LocalDate getEffectiveTo() {
        return effectiveTo;
    }

    public Long getSourceId() {
        return sourceId;
    }

    public boolean isDistancesEstimated() {
        return distancesEstimated;
    }

    public boolean isRunningDaysAssumed() {
        return runningDaysAssumed;
    }

    public List<RouteStop> getStops() {
        return Collections.unmodifiableList(stops);
    }

    public int getVersion() {
        return version;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
