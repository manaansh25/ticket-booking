package com.berthline.shared.error;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Turns every exception from the web layer into a problem response. The base class
 * covers Spring MVC's own exceptions (bad JSON, wrong method, unknown path, ...).
 * Rejected input values are never echoed back, because they may be secrets.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** One invalid input field. */
    public record InvalidField(String field, String message) {
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> handleApi(ApiException ex) {
        ProblemDetail problem = Problems.of(ex.errorCode(), ex.getMessage());
        ex.properties().forEach(problem::setProperty);
        return respond(problem);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> handleIntegrity(DataIntegrityViolationException ex) {
        // The database message names tables and values, so it is logged but not returned.
        log.warn("Database constraint rejected a request: {}", ex.getMostSpecificCause().getMessage());
        return respond(Problems.of(CommonError.CONFLICT, "The request conflicts with existing data."));
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> handleStaleUpdate(OptimisticLockingFailureException ex) {
        return respond(Problems.of(CommonError.CONFLICT,
                "This record was changed by someone else. Reload and try again."));
    }

    /**
     * Rethrown so Spring Security answers: 401 for anonymous callers, 403 otherwise.
     * Without this, the catch-all below would turn them into 500.
     */
    @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
    void leaveToSpringSecurity(RuntimeException ex) {
        throw ex;
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return respond(Problems.of(CommonError.INTERNAL_ERROR,
                "Something went wrong on our side. Quote the request id if you report it."));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<InvalidField> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> new InvalidField(e.getField(), e.getDefaultMessage()))
                .toList();
        return invalid(ex, errors, headers, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<InvalidField> errors = ex.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(e -> new InvalidField(
                                e instanceof FieldError field
                                        ? field.getField()
                                        : result.getMethodParameter().getParameterName(),
                                e.getDefaultMessage())))
                .toList();
        return invalid(ex, errors, headers, request);
    }

    /** All base-class handlers end here, so this is where their bodies get a code. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, status, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem
                && (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
            Problems.tag(problem, codeFor(status));
            if (ex instanceof NoResourceFoundException) {
                problem.setDetail("There is no endpoint at this path.");
            }
        }
        return response;
    }

    private ResponseEntity<Object> invalid(Exception ex, List<InvalidField> errors,
            HttpHeaders headers, WebRequest request) {
        ProblemDetail problem = Problems.of(CommonError.VALIDATION_FAILED, "One or more fields are invalid.");
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    private static CommonError codeFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> CommonError.NOT_FOUND;
            case 405 -> CommonError.METHOD_NOT_ALLOWED;
            case 415 -> CommonError.UNSUPPORTED_MEDIA_TYPE;
            default -> status.is4xxClientError() ? CommonError.BAD_REQUEST : CommonError.INTERNAL_ERROR;
        };
    }

    private static ResponseEntity<ProblemDetail> respond(ProblemDetail problem) {
        return ResponseEntity.status(problem.getStatus()).body(problem);
    }
}
