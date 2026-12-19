package com.berthline.fleet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** One coach in a composition, e.g. "B1", built from an active layout of the same class. */
@Entity
@Table(name = "composition_coach")
public class CompositionCoach {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "composition_id", nullable = false, updatable = false)
    private Composition composition;

    @Column(nullable = false)
    private short position;

    @Column(name = "coach_code", nullable = false, length = 5)
    private String coachCode;

    @Column(name = "travel_class", nullable = false, length = 3)
    private TravelClass travelClass;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layout_id", nullable = false)
    private CoachLayout layout;

    protected CompositionCoach() {
    }

    CompositionCoach(Composition composition, int position, String coachCode, CoachLayout layout) {
        this.composition = composition;
        this.position = (short) position;
        this.coachCode = coachCode;
        this.travelClass = layout.getTravelClass();
        this.layout = layout;
    }

    public Long getId() {
        return id;
    }

    public int getPosition() {
        return position;
    }

    public String getCoachCode() {
        return coachCode;
    }

    public TravelClass getTravelClass() {
        return travelClass;
    }

    public CoachLayout getLayout() {
        return layout;
    }
}
