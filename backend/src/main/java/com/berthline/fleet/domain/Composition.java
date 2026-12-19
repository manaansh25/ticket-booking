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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Which coaches a train runs with over a date range. Only a DRAFT may change: once PUBLISHED its
 * seats are what bookings point to.
 */
@Entity
@Table(name = "composition")
public class Composition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "train_id", nullable = false, updatable = false)
    private Long trainId;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FleetStatus status;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @OneToMany(mappedBy = "composition", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("position")
    private List<CompositionCoach> coaches = new ArrayList<>();

    @Version
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Composition() {
    }

    public Composition(Long trainId, int versionNo, LocalDate effectiveFrom, LocalDate effectiveTo, Instant now) {
        this.trainId = trainId;
        this.versionNo = versionNo;
        this.status = FleetStatus.DRAFT;
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void changeDates(LocalDate effectiveFrom, LocalDate effectiveTo, Instant now) {
        requireDraft();
        this.effectiveFrom = effectiveFrom;
        this.effectiveTo = effectiveTo;
        touch(now);
    }

    /** The caller flushes between this and {@link #addCoach}: Hibernate inserts before it deletes. */
    public void clearCoaches(Instant now) {
        requireDraft();
        coaches.clear();
        touch(now);
    }

    public void addCoach(String coachCode, CoachLayout layout) {
        requireDraft();
        coaches.add(new CompositionCoach(this, coaches.size(), coachCode, layout));
    }

    /** Records a change made outside the entity (seat quotas), so the version moves on. */
    public void touch(Instant now) {
        requireDraft();
        this.updatedAt = now;
    }

    public void publish(Instant now) {
        requireDraft();
        this.status = FleetStatus.PUBLISHED;
        this.updatedAt = now;
    }

    public void retire(Instant now) {
        if (status != FleetStatus.PUBLISHED) {
            throw new IllegalStateException("Only a published composition can be retired");
        }
        this.status = FleetStatus.RETIRED;
        this.updatedAt = now;
    }

    private void requireDraft() {
        if (status != FleetStatus.DRAFT) {
            throw new IllegalStateException("Only a draft composition can be changed");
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

    public FleetStatus getStatus() {
        return status;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public LocalDate getEffectiveTo() {
        return effectiveTo;
    }

    public List<CompositionCoach> getCoaches() {
        return Collections.unmodifiableList(coaches);
    }

    public int getVersion() {
        return version;
    }
}
