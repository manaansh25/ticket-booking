package com.berthline.fleet.domain;

/** Where a passenger sits or sleeps. Sleeper berths first, then chair-car seats. */
public enum BerthType {
    LB("Lower"), MB("Middle"), UB("Upper"), SL("Side lower"), SU("Side upper"),
    WS("Window"), MS("Middle seat"), AS("Aisle");

    private final String label;

    BerthType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
