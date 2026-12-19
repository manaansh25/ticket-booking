package com.berthline.shared.error;

import com.berthline.shared.web.RequestIdFilter;
import org.slf4j.MDC;
import org.springframework.http.ProblemDetail;

/** Builds RFC 9457 problem responses so every error has the same shape. */
public final class Problems {

    private Problems() {
    }

    public static ProblemDetail of(ErrorCode error, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(error.status(), detail);
        problem.setTitle(error.title());
        tag(problem, error);
        return problem;
    }

    /** Adds the stable code and the request id used to find the matching log lines. */
    static void tag(ProblemDetail problem, ErrorCode error) {
        problem.setProperty("code", error.code());
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId != null) {
            problem.setProperty("requestId", requestId);
        }
    }
}
