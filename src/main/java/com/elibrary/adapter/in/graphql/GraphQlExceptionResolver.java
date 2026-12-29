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
        return GraphqlErrorBuilder.newError(env)
                .errorType(code.graphQlErrorType())
                .message(message)
                .extensions(Map.of(
                        "errorCode", code.name(),
                        "classification", code.graphQlClassification(),
                        "traceId", TraceIdFilter.currentTraceId(),
                        "timestamp", clock.instant().toString()
                ))
                .build();
    }
}
