package com.berthline.railway.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalTime;

@Entity
@Table(name = "route_stop")
public class RouteStop {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "route_version_id", nullable = false, updatable = false)
    private RouteVersion routeVersion;

    @Column(nullable = false)
    private short seq;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "station_id", nullable = false)
    private Station station;

    @Column(name = "arrival_time")
    private LocalTime arrivalTime;

    @Column(name = "arrival_day")
    private Short arrivalDay;

    @Column(name = "departure_time")
    private LocalTime departureTime;

    @Column(name = "departure_day")
    private Short departureDay;

    @Column(name = "distance_km", nullable = false)
    private int distanceKm;

    @Column(name = "boarding_allowed", nullable = false)
    private boolean boardingAllowed;

    @Column(name = "deboarding_allowed", nullable = false)
    private boolean deboardingAllowed;

    protected RouteStop() {
    }

    RouteStop(RouteVersion routeVersion, short seq, Station station, StopDraft draft) {
        this.routeVersion = routeVersion;
        this.seq = seq;
        this.station = station;
        this.arrivalTime = draft.arrivalTime();
        this.arrivalDay = toShort(draft.arrivalDay());
        this.departureTime = draft.departureTime();
        this.departureDay = toShort(draft.departureDay());
        this.distanceKm = draft.distanceKm();
        this.boardingAllowed = draft.boardingAllowed();
        this.deboardingAllowed = draft.deboardingAllowed();
    }

    public StopDraft toDraft() {
        return new StopDraft(station.getCode(), arrivalTime, toInteger(arrivalDay), departureTime,
                toInteger(departureDay), distanceKm, boardingAllowed, deboardingAllowed);
    }

    private static Short toShort(Integer value) {
        return value == null ? null : value.shortValue();
    }

    private static Integer toInteger(Short value) {
        return value == null ? null : value.intValue();
    }

    public short getSeq() {
        return seq;
    }

    public Station getStation() {
        return station;
    }

    public LocalTime getArrivalTime() {
        return arrivalTime;
    }

    public Short getArrivalDay() {
        return arrivalDay;
    }

    public LocalTime getDepartureTime() {
        return departureTime;
    }

    public Short getDepartureDay() {
        return departureDay;
    }

    public int getDistanceKm() {
        return distanceKm;
    }

    public boolean isBoardingAllowed() {
        return boardingAllowed;
    }

    public boolean isDeboardingAllowed() {
        return deboardingAllowed;
    }
}
