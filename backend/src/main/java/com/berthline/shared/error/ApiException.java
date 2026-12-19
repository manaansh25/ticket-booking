package com.berthline.shared.error;

import java.util.Map;

/**
 * The one exception business code throws for an expected failure. Being unchecked,
 * it also rolls back the surrounding {@code @Transactional} method.
 */
public class ApiException extends RuntimeException {

    private final transient ErrorCode errorCode;
    private final transient Map<String, Object> properties;

    public ApiException(ErrorCode errorCode, String detail) {
        this(errorCode, detail, Map.of());
    }

    /**
     * @param detail     safe to show to the client
     * @param properties extra response fields, e.g. the list of conflicting seats
     */
    public ApiException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
        super(detail);
        this.errorCode = errorCode;
        this.properties = Map.copyOf(properties);
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public Map<String, Object> properties() {
        return properties;
    }
}
