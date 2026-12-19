package com.berthline.fleet.domain;

import static com.berthline.fleet.domain.BerthType.AS;
import static com.berthline.fleet.domain.BerthType.LB;
import static com.berthline.fleet.domain.BerthType.MB;
import static com.berthline.fleet.domain.BerthType.MS;
import static com.berthline.fleet.domain.BerthType.SL;
import static com.berthline.fleet.domain.BerthType.SU;
import static com.berthline.fleet.domain.BerthType.UB;
import static com.berthline.fleet.domain.BerthType.WS;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

/** The six classes from the travel_class table, written in JSON and SQL by their codes ("3A"). */
public enum TravelClass {
    AC1("1A", "AC First Class", "H", EnumSet.of(LB, UB)),
    AC2("2A", "AC 2 Tier", "A", EnumSet.of(LB, UB, SL, SU)),
    AC3("3A", "AC 3 Tier", "B", EnumSet.of(LB, MB, UB, SL, SU)),
    EC("EC", "Executive Chair Car", "E", EnumSet.of(WS, AS)),
    CC("CC", "AC Chair Car", "C", EnumSet.of(WS, MS, AS)),
    SLEEPER("SL", "Sleeper", "S", EnumSet.of(LB, MB, UB, SL, SU));

    private final String code;
    private final String label;
    private final String coachPrefix;
    private final Set<BerthType> berthTypes;

    TravelClass(String code, String label, String coachPrefix, Set<BerthType> berthTypes) {
        this.code = code;
        this.label = label;
        this.coachPrefix = coachPrefix;
        this.berthTypes = berthTypes;
    }

    @JsonValue
    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public String coachPrefix() {
        return coachPrefix;
    }

    public Set<BerthType> berthTypes() {
        return berthTypes;
    }

    @JsonCreator
    public static TravelClass fromCode(String code) {
        return Arrays.stream(values()).filter(c -> c.code.equalsIgnoreCase(code)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown travel class " + code));
    }
}
