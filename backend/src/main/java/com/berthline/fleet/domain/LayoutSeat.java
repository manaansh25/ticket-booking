package com.berthline.fleet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "layout_seat")
public class LayoutSeat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layout_id", nullable = false, updatable = false)
    private CoachLayout layout;

    @Column(name = "seat_no", nullable = false)
    private short seatNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "berth_type", nullable = false, length = 2)
    private BerthType berthType;

    @Column(name = "bay_no")
    private Short bayNo;

    @Column(name = "cabin_code", length = 4)
    private String cabinCode;

    @Column(name = "grid_row", nullable = false)
    private short gridRow;

    @Column(name = "grid_col", nullable = false)
    private short gridCol;

    @Column(name = "rac_capable", nullable = false)
    private boolean racCapable;

    protected LayoutSeat() {
    }

    LayoutSeat(CoachLayout layout, LayoutSeatDraft d) {
        this.layout = layout;
        this.seatNo = (short) d.seatNo();
        this.berthType = d.berthType();
        this.bayNo = d.bayNo() == null ? null : d.bayNo().shortValue();
        this.cabinCode = d.cabinCode();
        this.gridRow = (short) d.gridRow();
        this.gridCol = (short) d.gridCol();
        this.racCapable = d.racCapable();
    }

    public LayoutSeatDraft toDraft() {
        return new LayoutSeatDraft(seatNo, berthType, bayNo == null ? null : bayNo.intValue(), cabinCode,
                gridRow, gridCol, racCapable);
    }
}
