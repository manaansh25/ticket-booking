package com.berthline.shared.error;

import org.springframework.http.HttpStatus;

/**
 * A stable, machine-readable error identifier. Clients branch on {@link #code()},
 * never on the human-readable text. Each module declares its own enum
 * (for example SEAT_UNAVAILABLE in the reservation module).
 */
public interface ErrorCode {

    String code();

    HttpStatus status();

    String title();
}
