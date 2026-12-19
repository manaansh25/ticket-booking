package com.berthline.fleet.domain;

/**
 * One seat of a layout as entered or generated. {@code gridRow}/{@code gridCol} place it on the
 * seat-map drawing (columns along the coach, rows across it); {@code bayNo} groups seats of one
 * bay, cabin or seat row.
 */
public record LayoutSeatDraft(int seatNo, BerthType berthType, Integer bayNo, String cabinCode,
        int gridRow, int gridCol, boolean racCapable) {
}
