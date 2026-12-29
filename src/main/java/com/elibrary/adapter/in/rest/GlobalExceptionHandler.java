package com.elibrary.adapter.in.rest;

import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

/** Maps domain, validation, and security exceptions into RFC 9457 Problem Details (`application/problem+json`). */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    private final Clock clock;

    public GlobalExceptionHandler(Clock clock) {
        this.clock = clock;
    }

    @ExceptionHandler(DomainException.class)
    public ResponseEntity<ProblemDetail> handleDomainException(DomainException ex, HttpServletRequest request) {
        List<FieldErrorPayload> fieldErrors = ex.fieldViolations().stream()
                .map(v -> new FieldErrorPayload(v.field(), v.message(), v.rejectedValue()))
                .toList();
        return buildProblem(ex.errorCode(), ex.getMessage(), request.getRequestURI(), fieldErrors);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpServletRequest request
    ) {
        List<FieldErrorPayload> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> new FieldErrorPayload(
                        fe.getField(),
                        fe.getDefaultMessage(),
                        isSensitiveField(fe.getField()) ? null : fe.getRejectedValue()
                ))
                .toList();
        return buildProblem(
                ErrorCode.VALIDATION_FAILED,
                "One or more request fields failed validation.",
                request.getRequestURI(),
                fieldErrors
        );
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ProblemDetail> handleHandlerMethodValidation(
            HandlerMethodValidationException ex,
            HttpServletRequest request
    ) {
        List<FieldErrorPayload> fieldErrors = new ArrayList<>();
        ex.getParameterValidationResults().forEach(result -> {
            String paramName = result.getMethodParameter().getParameterName();
            result.getResolvableErrors().forEach(err -> {
                String field = err instanceof FieldError fe ? fe.getField() : paramName;
                fieldErrors.add(new FieldErrorPayload(field, err.getDefaultMessage(), result.getArgument()));
            });
        });
        return buildProblem(
                ErrorCode.VALIDATION_FAILED,
                "One or more request parameters failed validation.",
                request.getRequestURI(),
                fieldErrors
        );
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolation(
            ConstraintViolationException ex,
            HttpServletRequest request
    ) {
        List<FieldErrorPayload> fieldErrors = ex.getConstraintViolations().stream()
                .map(cv -> new FieldErrorPayload(
                        cv.getPropertyPath().toString(),
                        cv.getMessage(),
                        cv.getInvalidValue()
                ))
                .toList();
        return buildProblem(
                ErrorCode.VALIDATION_FAILED,
                "One or more request parameters failed validation.",
                request.getRequestURI(),
                fieldErrors
        );
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request
    ) {
        List<FieldErrorPayload> fieldErrors = List.of(
                new FieldErrorPayload(ex.getName(), "Invalid value format.", ex.getValue())
        );
        return buildProblem(
                ErrorCode.VALIDATION_FAILED,
                "Invalid parameter value for '" + ex.getName() + "'.",
                request.getRequestURI(),
                fieldErrors
        );
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleNotReadable(
            HttpMessageNotReadableException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                ErrorCode.VALIDATION_FAILED,
                "Malformed JSON request body.",
                request.getRequestURI(),
                List.of()
        );
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> handleAuthentication(
            AuthenticationException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                ErrorCode.UNAUTHORIZED,
                "Authentication is required or the provided credentials are invalid.",
                request.getRequestURI(),
                List.of()
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(
            AccessDeniedException ex,
            HttpServletRequest request
    ) {
        return buildProblem(
                ErrorCode.FORBIDDEN,
                "You do not have permission to access this resource.",
                request.getRequestURI(),
                List.of()
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request) {
        String traceId = TraceIdFilter.currentTraceId();
        log.error("Unhandled exception [traceId={}] on {} {}", traceId, request.getMethod(), request.getRequestURI(), ex);
        return buildProblem(
                ErrorCode.INTERNAL_ERROR,
                "An unexpected internal error occurred. Reference the traceId when reporting.",
                request.getRequestURI(),
                List.of()
        );
    }

    public ResponseEntity<ProblemDetail> buildProblem(
            ErrorCode code,
            String detail,
            String instancePath,
            List<FieldErrorPayload> fieldErrors
    ) {
        HttpStatus status = httpStatusFor(code);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(code.typeUri()));
        problem.setTitle(code.title());
        problem.setInstance(URI.create(instancePath));
        problem.setProperty("errorCode", code.name());
        problem.setProperty("timestamp", clock.instant());
        problem.setProperty("traceId", TraceIdFilter.currentTraceId());
        if (fieldErrors != null && !fieldErrors.isEmpty()) {
            problem.setProperty("fieldErrors", fieldErrors);
        }
        return ResponseEntity.status(status)
                .header(HttpHeaders.CONTENT_TYPE, PROBLEM_JSON.toString())
                .body(problem);
    }

    public static HttpStatus httpStatusFor(ErrorCode code) {
        return switch (code) {
            case VALIDATION_FAILED -> HttpStatus.BAD_REQUEST;
            case UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case FORBIDDEN, LOAN_NOT_ACTIVE, LOAN_EXPIRED -> HttpStatus.FORBIDDEN;
            case RESOURCE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case BOOK_UNAVAILABLE, ALREADY_BORROWED, LOAN_LIMIT_EXCEEDED,
                 LOAN_ALREADY_EXPIRED, REQUEST_IN_PROGRESS -> HttpStatus.CONFLICT;
            case IDEMPOTENCY_KEY_MISMATCH -> HttpStatus.UNPROCESSABLE_ENTITY;
            case INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private static boolean isSensitiveField(String field) {
        return field != null && field.toLowerCase().contains("password");
    }

    public record FieldErrorPayload(String field, String message, Object rejectedValue) {
    }
}
