package com.elibrary.adapter.in.graphql;

import com.elibrary.adapter.in.rest.TraceIdFilter;
import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.execution.DataFetcherExceptionResolverAdapter;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;

/** Maps application, security, and validation exceptions into structured GraphQL `errors[].extensions`. */
@Component
public class GraphQlExceptionResolver extends DataFetcherExceptionResolverAdapter {

    private static final Logger log = LoggerFactory.getLogger(GraphQlExceptionResolver.class);

    private final Clock clock;

    public GraphQlExceptionResolver(Clock clock) {
        this.clock = clock;
    }

    @Override
    protected GraphQLError resolveToSingleError(Throwable ex, DataFetchingEnvironment env) {
        if (ex instanceof DomainException domainEx) {
            return buildError(domainEx.errorCode(), domainEx.getMessage(), env);
        }
        if (ex instanceof AuthenticationException) {
            return buildError(
                    ErrorCode.UNAUTHORIZED,
                    "Authentication is required to access this query.",
                    env
            );
        }
        if (ex instanceof AccessDeniedException) {
            return buildError(
                    ErrorCode.UNAUTHORIZED,
                    "Authentication is required to access this query.",
                    env
            );
        }
        if (ex instanceof ConstraintViolationException || ex instanceof IllegalArgumentException) {
            return buildError(ErrorCode.VALIDATION_FAILED, ex.getMessage(), env);
        }

        String traceId = TraceIdFilter.currentTraceId();
        log.error("Unhandled GraphQL exception [traceId={}]", traceId, ex);
        return buildError(
                ErrorCode.INTERNAL_ERROR,
                "An unexpected internal error occurred. Reference the traceId when reporting.",
                env
        );
    }

    private GraphQLError buildError(ErrorCode code, String message, DataFetchingEnvironment env) {
        ErrorType errorType = graphQlErrorTypeFor(code);
        return GraphqlErrorBuilder.newError(env)
                .errorType(errorType)
                .message(message)
                .extensions(Map.of(
                        "errorCode", code.name(),
                        "classification", graphQlClassificationFor(code, errorType),
                        "traceId", TraceIdFilter.currentTraceId(),
                        "timestamp", clock.instant().toString()
                ))
                .build();
    }

    private static ErrorType graphQlErrorTypeFor(ErrorCode code) {
        return switch (code) {
            case VALIDATION_FAILED, BOOK_UNAVAILABLE, ALREADY_BORROWED,
                 LOAN_LIMIT_EXCEEDED, LOAN_ALREADY_EXPIRED, REQUEST_IN_PROGRESS,
                 IDEMPOTENCY_KEY_MISMATCH -> ErrorType.BAD_REQUEST;
            case UNAUTHORIZED -> ErrorType.UNAUTHORIZED;
            case FORBIDDEN, LOAN_NOT_ACTIVE, LOAN_EXPIRED -> ErrorType.FORBIDDEN;
            case RESOURCE_NOT_FOUND -> ErrorType.NOT_FOUND;
            case INTERNAL_ERROR -> ErrorType.INTERNAL_ERROR;
        };
    }

    private static String graphQlClassificationFor(ErrorCode code, ErrorType errorType) {
        return switch (code) {
            case BOOK_UNAVAILABLE, ALREADY_BORROWED, LOAN_LIMIT_EXCEEDED,
                 LOAN_ALREADY_EXPIRED, REQUEST_IN_PROGRESS -> "CONFLICT";
            default -> errorType.name();
        };
    }
}
