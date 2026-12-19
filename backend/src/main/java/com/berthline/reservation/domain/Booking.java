package com.berthline.reservation.domain;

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
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A reservation for one or more passengers on one journey. Status changes only through {@link #moveTo}. */
@Entity
@Table(name = "booking")
public class Booking {

    /** Facts about the journey copied when the booking is made (the run's timetable is frozen). */
    public record JourneySnapshot(long runId, int fromSeq, int toSeq, long boardingStationId, long destinationStationId,
            String trainNumber, String trainName, String boardingCode, String boardingName, String destinationCode,
            String destinationName, LocalDateTime departureAt, LocalDateTime arrivalAt, LocalDate journeyDate) {
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_ref", nullable = false, updatable = false)
    private UUID publicRef;

    @JdbcTypeCode(SqlTypes.CHAR)  // char(10) in the database
    @Column(length = 10)
    private String pnr;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "run_id", nullable = false, updatable = false)
    private Long runId;

    @Column(name = "from_seq", nullable = false, updatable = false)
    private short fromSeq;

    @Column(name = "to_seq", nullable = false, updatable = false)
    private short toSeq;

    @Column(name = "boarding_station_id", nullable = false, updatable = false)
    private Long boardingStationId;

    @Column(name = "destination_station_id", nullable = false, updatable = false)
    private Long destinationStationId;

    @Column(name = "train_number", nullable = false, updatable = false, length = 5)
    private String trainNumber;

    @Column(name = "train_name", nullable = false, updatable = false, length = 100)
    private String trainName;

    @Column(name = "boarding_code", nullable = false, updatable = false, length = 8)
    private String boardingCode;

    @Column(name = "boarding_name", nullable = false, updatable = false, length = 100)
    private String boardingName;

    @Column(name = "destination_code", nullable = false, updatable = false, length = 8)
    private String destinationCode;

    @Column(name = "destination_name", nullable = false, updatable = false, length = 100)
    private String destinationName;

    @Column(name = "departure_at", nullable = false, updatable = false)
    private LocalDateTime departureAt;

    @Column(name = "arrival_at", nullable = false, updatable = false)
    private LocalDateTime arrivalAt;

    @Column(name = "journey_date", nullable = false, updatable = false)
    private LocalDate journeyDate;

    @Column(name = "travel_class", nullable = false, updatable = false, length = 3)
    private String travelClass;

    @Column(nullable = false, updatable = false, length = 10)
    private String quota;

    @Enumerated(EnumType.STRING)
    @Column(name = "allocation_mode", nullable = false, updatable = false, length = 6)
    private AllocationMode allocationMode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BookingStatus status;

    @Column(name = "hold_expires_at")
    private Instant holdExpiresAt;

    @Column(name = "fare_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal fareTotal;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "fare_breakdown", nullable = false, updatable = false)
    private String fareBreakdown;

    @OneToMany(mappedBy = "booking", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("ordinal")
    private List<BookingPassenger> passengers = new ArrayList<>();

    @Version
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected Booking() {
    }

    /** A new booking whose seats are held until {@code holdExpiresAt}. */
    public Booking(long userId, JourneySnapshot j, String travelClass, String quota, AllocationMode mode,
            BigDecimal fareTotal, String fareBreakdown, Instant holdExpiresAt, Instant now) {
        this.publicRef = UUID.randomUUID();
        this.userId = userId;
        this.runId = j.runId();
        this.fromSeq = (short) j.fromSeq();
        this.toSeq = (short) j.toSeq();
        this.boardingStationId = j.boardingStationId();
        this.destinationStationId = j.destinationStationId();
        this.trainNumber = j.trainNumber();
        this.trainName = j.trainName();
        this.boardingCode = j.boardingCode();
        this.boardingName = j.boardingName();
        this.destinationCode = j.destinationCode();
        this.destinationName = j.destinationName();
        this.departureAt = j.departureAt();
        this.arrivalAt = j.arrivalAt();
        this.journeyDate = j.journeyDate();
        this.travelClass = travelClass;
        this.quota = quota;
        this.allocationMode = mode;
        this.status = BookingStatus.LOCKED;
        this.fareTotal = fareTotal;
        this.fareBreakdown = fareBreakdown;
        this.holdExpiresAt = holdExpiresAt;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** {@code status} is CNF, RAC (with a berth and RAC number) or WL (no berth, a waiting-list number). */
    public BookingPassenger addPassenger(String name, int age, String gender, String berthPreference, String status,
            String coachCode, Integer seatNo, String berthType, Integer racNo, Integer wlNo, BigDecimal fare) {
        BookingPassenger passenger = new BookingPassenger(this, passengers.size() + 1, name, age, gender, berthPreference,
                status, coachCode, seatNo, berthType, racNo, wlNo, fare);
        passengers.add(passenger);
        return passenger;
    }

    /** @throws IllegalStateException if the lifecycle does not allow the move (a programming error) */
    public BookingStatus moveTo(BookingStatus next, Instant now) {
        if (!status.canMoveTo(next)) {
            throw new IllegalStateException("A booking cannot move from " + status + " to " + next);
        }
        BookingStatus previous = status;
        status = next;
        if (!next.holdsSeats()) {
            holdExpiresAt = null;
        }
        if (next == BookingStatus.CONFIRMED) {
            confirmedAt = now;
        } else if (next == BookingStatus.CANCELLED) {
            cancelledAt = now;
        }
        updatedAt = now;
        return previous;
    }

    /** Given once, when the booking is confirmed. */
    public void assignPnr(String newPnr) {
        if (pnr != null) {
            throw new IllegalStateException("The booking already has PNR " + pnr);
        }
        pnr = newPnr;
    }

    public void touch(Instant now) {
        updatedAt = now;
    }

    public java.util.Optional<BookingPassenger> passenger(long passengerId) {
        return passengers.stream().filter(p -> p.getId() == passengerId).findFirst();
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    /** Pushes the hold expiry later (never earlier). Only while seats are held. */
    public void extendHold(Instant until, Instant now) {
        if (!status.holdsSeats()) {
            throw new IllegalStateException("Only a booking holding seats can have its hold extended");
        }
        if (until.isAfter(holdExpiresAt)) {
            holdExpiresAt = until;
            updatedAt = now;
        }
    }

    public Long getId() {
        return id;
    }

    public UUID getPublicRef() {
        return publicRef;
    }

    public String getPnr() {
        return pnr;
    }

    public Long getUserId() {
        return userId;
    }

    public Long getRunId() {
        return runId;
    }

    public int getFromSeq() {
        return fromSeq;
    }

    public int getToSeq() {
        return toSeq;
    }

    public String getTrainNumber() {
        return trainNumber;
    }

    public String getTrainName() {
        return trainName;
    }

    public String getBoardingCode() {
        return boardingCode;
    }

    public String getBoardingName() {
        return boardingName;
    }

    public String getDestinationCode() {
        return destinationCode;
    }

    public String getDestinationName() {
        return destinationName;
    }

    public LocalDateTime getDepartureAt() {
        return departureAt;
    }

    public LocalDateTime getArrivalAt() {
        return arrivalAt;
    }

    public LocalDate getJourneyDate() {
        return journeyDate;
    }

    public String getTravelClass() {
        return travelClass;
    }

    public String getQuota() {
        return quota;
    }

    public AllocationMode getAllocationMode() {
        return allocationMode;
    }

    public BookingStatus getStatus() {
        return status;
    }

    public Instant getHoldExpiresAt() {
        return holdExpiresAt;
    }

    public BigDecimal getFareTotal() {
        return fareTotal;
    }

    public String getFareBreakdown() {
        return fareBreakdown;
    }

    public List<BookingPassenger> getPassengers() {
        return Collections.unmodifiableList(passengers);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
