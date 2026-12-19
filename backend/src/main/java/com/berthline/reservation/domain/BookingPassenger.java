package com.berthline.reservation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "booking_passenger")
public class BookingPassenger {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "booking_id", nullable = false, updatable = false)
    private Booking booking;

    @Column(nullable = false)
    private short ordinal;

    @Column(nullable = false, length = 60)
    private String name;

    @Column(nullable = false)
    private short age;

    @JdbcTypeCode(SqlTypes.CHAR)  // char(1) in the database
    @Column(nullable = false, length = 1)
    private String gender;

    @Column(name = "berth_preference", length = 2)
    private String berthPreference;

    /** Current status: CNF, RAC, WL or CAN. */
    @Column(nullable = false, length = 3)
    private String status;

    /** Status when booked (CNF, RAC or WL); printed on the ticket and never changes. */
    @Column(name = "booked_status", nullable = false, updatable = false, length = 3)
    private String bookedStatus;

    @Column(name = "rac_no", updatable = false)
    private Integer racNo;

    @Column(name = "wl_no", updatable = false)
    private Integer wlNo;

    @Column(name = "coach_code", length = 5)
    private String coachCode;

    @Column(name = "seat_no")
    private Short seatNo;

    @Column(name = "berth_type", length = 2)
    private String berthType;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal fare;

    protected BookingPassenger() {
    }

    BookingPassenger(Booking booking, int ordinal, String name, int age, String gender, String berthPreference,
            String status, String coachCode, Integer seatNo, String berthType, Integer racNo, Integer wlNo, BigDecimal fare) {
        this.booking = booking;
        this.ordinal = (short) ordinal;
        this.name = name;
        this.age = (short) age;
        this.gender = gender;
        this.berthPreference = berthPreference;
        this.status = status;
        this.bookedStatus = status;
        this.racNo = racNo;
        this.wlNo = wlNo;
        this.coachCode = coachCode;
        this.seatNo = seatNo == null ? null : seatNo.shortValue();
        this.berthType = berthType;
        this.fare = fare;
    }

    /** The passenger no longer travels. The berth they had is kept on record (the ticket shows it). */
    public void cancel() {
        if ("CAN".equals(status)) {
            throw new IllegalStateException("Passenger " + ordinal + " is already cancelled");
        }
        status = "CAN";
    }

    /** Moves up: RAC to CNF, or WL to RAC or CNF, onto the given berth. */
    public void promote(String newStatus, String newCoach, int newSeatNo, String newBerthType) {
        boolean allowed = ("RAC".equals(status) && "CNF".equals(newStatus))
                || ("WL".equals(status) && ("RAC".equals(newStatus) || "CNF".equals(newStatus)));
        if (!allowed) {
            throw new IllegalStateException("A " + status + " passenger cannot move to " + newStatus);
        }
        status = newStatus;
        coachCode = newCoach;
        seatNo = (short) newSeatNo;
        berthType = newBerthType;
    }

    public boolean isCancelled() {
        return "CAN".equals(status);
    }

    public Long getId() {
        return id;
    }

    public int getOrdinal() {
        return ordinal;
    }

    public String getName() {
        return name;
    }

    public int getAge() {
        return age;
    }

    public String getGender() {
        return gender;
    }

    public String getBerthPreference() {
        return berthPreference;
    }

    public String getStatus() {
        return status;
    }

    public String getBookedStatus() {
        return bookedStatus;
    }

    public Integer getRacNo() {
        return racNo;
    }

    public Integer getWlNo() {
        return wlNo;
    }

    /** Has a berth (confirmed or RAC), as opposed to waiting. */
    public boolean isSeated() {
        return "CNF".equals(status) || "RAC".equals(status);
    }

    public String getCoachCode() {
        return coachCode;
    }

    public Short getSeatNo() {
        return seatNo;
    }

    public String getBerthType() {
        return berthType;
    }

    public BigDecimal getFare() {
        return fare;
    }
}
