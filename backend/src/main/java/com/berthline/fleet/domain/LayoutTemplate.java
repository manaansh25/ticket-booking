package com.berthline.fleet.domain;

import static com.berthline.fleet.domain.BerthType.AS;
import static com.berthline.fleet.domain.BerthType.LB;
import static com.berthline.fleet.domain.BerthType.MB;
import static com.berthline.fleet.domain.BerthType.MS;
import static com.berthline.fleet.domain.BerthType.SL;
import static com.berthline.fleet.domain.BerthType.SU;
import static com.berthline.fleet.domain.BerthType.UB;
import static com.berthline.fleet.domain.BerthType.WS;

import java.util.ArrayList;
import java.util.List;

/**
 * Starting points for common coach types. These are simulation layouts in the familiar Indian
 * Railways numbering pattern (for example a sleeper bay numbered LB, MB, UB, LB, MB, UB, SL, SU);
 * they are not claimed to match any particular real coach, and administrators can edit copies.
 */
public enum LayoutTemplate {

    SL_72(TravelClass.SLEEPER, "Sleeper, 72 berths in 9 bays of 8", 5, 18),
    AC3_72(TravelClass.AC3, "AC 3 Tier, 72 berths in 9 bays of 8", 5, 18),
    AC2_48(TravelClass.AC2, "AC 2 Tier, 48 berths in 8 bays of 6", 4, 16),
    AC1_24(TravelClass.AC1, "AC First Class, 24 berths in 6 cabins of 4", 3, 12),
    CC_75(TravelClass.CC, "AC Chair Car, 75 seats in 15 rows of 3 + 2", 6, 15),
    EC_56(TravelClass.EC, "Executive Chair Car, 56 seats in 14 rows of 2 + 2", 5, 14);

    private final TravelClass travelClass;
    private final String description;
    private final int gridRows;
    private final int gridCols;

    LayoutTemplate(TravelClass travelClass, String description, int gridRows, int gridCols) {
        this.travelClass = travelClass;
        this.description = description;
        this.gridRows = gridRows;
        this.gridCols = gridCols;
    }

    public TravelClass travelClass() {
        return travelClass;
    }

    public String description() {
        return description;
    }

    public int gridRows() {
        return gridRows;
    }

    public int gridCols() {
        return gridCols;
    }

    public List<LayoutSeatDraft> seats() {
        return switch (this) {
            case SL_72, AC3_72 -> threeTierBays(9);
            case AC2_48 -> twoTierBays(8);
            case AC1_24 -> cabins(6);
            case CC_75 -> chairRows(15, new BerthType[] {WS, MS, AS, AS, WS}, new int[] {0, 1, 2, 4, 5});
            case EC_56 -> chairRows(14, new BerthType[] {WS, AS, AS, WS}, new int[] {0, 1, 3, 4});
        };
    }

    /**
     * Each bay takes two grid columns. Rows 0-2 hold upper, middle and lower berths of the two
     * facing sides, row 3 is the aisle, row 4 the side berths.
     */
    private static List<LayoutSeatDraft> threeTierBays(int bays) {
        BerthType[] types = {LB, MB, UB, LB, MB, UB, SL, SU};
        int[] rows = {2, 1, 0, 2, 1, 0, 4, 4};
        int[] colOffset = {0, 0, 0, 1, 1, 1, 0, 1};
        List<LayoutSeatDraft> seats = new ArrayList<>();
        for (int bay = 1; bay <= bays; bay++) {
            for (int i = 0; i < 8; i++) {
                seats.add(new LayoutSeatDraft((bay - 1) * 8 + i + 1, types[i], bay, null, rows[i],
                        (bay - 1) * 2 + colOffset[i], types[i] == SL));
            }
        }
        return seats;
    }

    /** Bays of 6: two lower/upper pairs facing each other (rows 0-1), aisle (row 2), side berths (row 3). */
    private static List<LayoutSeatDraft> twoTierBays(int bays) {
        BerthType[] types = {LB, UB, LB, UB, SL, SU};
        int[] rows = {1, 0, 1, 0, 3, 3};
        int[] colOffset = {0, 0, 1, 1, 0, 1};
        List<LayoutSeatDraft> seats = new ArrayList<>();
        for (int bay = 1; bay <= bays; bay++) {
            for (int i = 0; i < 6; i++) {
                seats.add(new LayoutSeatDraft((bay - 1) * 6 + i + 1, types[i], bay, null, rows[i],
                        (bay - 1) * 2 + colOffset[i], types[i] == SL));
            }
        }
        return seats;
    }

    /** Closed cabins of four (cabin A, B, ...): lower/upper pairs in rows 0-1, corridor in row 2. */
    private static List<LayoutSeatDraft> cabins(int count) {
        BerthType[] types = {LB, UB, LB, UB};
        int[] rows = {1, 0, 1, 0};
        int[] colOffset = {0, 0, 1, 1};
        List<LayoutSeatDraft> seats = new ArrayList<>();
        for (int cabin = 1; cabin <= count; cabin++) {
            String code = String.valueOf((char) ('A' + cabin - 1));
            for (int i = 0; i < 4; i++) {
                seats.add(new LayoutSeatDraft((cabin - 1) * 4 + i + 1, types[i], cabin, code, rows[i],
                        (cabin - 1) * 2 + colOffset[i], false));
            }
        }
        return seats;
    }

    /** Seat rows across the coach, one grid column per row; the gap in {@code rowPositions} is the aisle. */
    private static List<LayoutSeatDraft> chairRows(int count, BerthType[] types, int[] rowPositions) {
        List<LayoutSeatDraft> seats = new ArrayList<>();
        for (int row = 1; row <= count; row++) {
            for (int i = 0; i < types.length; i++) {
                seats.add(new LayoutSeatDraft((row - 1) * types.length + i + 1, types[i], row, null,
                        rowPositions[i], row - 1, false));
            }
        }
        return seats;
    }
}
