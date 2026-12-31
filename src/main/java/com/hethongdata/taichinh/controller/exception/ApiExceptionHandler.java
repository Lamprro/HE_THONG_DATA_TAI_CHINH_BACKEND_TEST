package com.hethongdata.taichinh.controller.exception;

import com.hethongdata.taichinh.application.port.error.ExternalFetchException;
import com.hethongdata.taichinh.application.port.error.ExternalErrorCategory;
import com.hethongdata.taichinh.dto.ApiErrorResponse;
import com.hethongdata.taichinh.service.ingestion.IngestionExecutionException;
import com.hethongdata.taichinh.service.user.UserReadSupport.InvalidPaginationException;

import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.connector.ClientAbortException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import java.io.IOException;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.time.Instant;
import java.util.UUID;

/**
 * The sole HTTP exception boundary for controllers. Services throw meaningful exceptions; this
 * class converts them to one stable API error contract and logs diagnostics for dev/operations.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiErrorResponse> validation(MethodArgumentNotValidException exception) {
        var violation = exception.getBindingResult().getFieldError();
        if (violation == null) return error(HttpStatus.BAD_REQUEST, "VALIDATION", null, null, "Invalid request.");
        return invalidField("INVALID_FIELD", violation.getField(),
                violation.getField() + " " + violation.getDefaultMessage());
    }

    private static ResponseEntity<ApiErrorResponse> invalidField(String code, String field, String message) {
        return ResponseEntity.badRequest().body(
                new ApiErrorResponse(Instant.now(), "VALIDATION", null, null, message, code, field));
    }

    @ExceptionHandler({IllegalArgumentException.class, InvalidPaginationException.class})
    ResponseEntity<ApiErrorResponse> invalidRequest(RuntimeException exception) {
        LOGGER.warn("Invalid request argument: {}", exception.getMessage());
        return error(
                HttpStatus.BAD_REQUEST,
                "VALIDATION",
                null,
                null,
                exception.getMessage() == null ? "Invalid request." : exception.getMessage());
    }

    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiErrorResponse> unsupportedMethod(org.springframework.web.HttpRequestMethodNotSupportedException exception) {
        var response=error(HttpStatus.METHOD_NOT_ALLOWED,"METHOD_NOT_ALLOWED",null,null,"This endpoint does not support that HTTP method");
        var headers=new org.springframework.http.HttpHeaders();
        if(exception.getSupportedHttpMethods()!=null) headers.setAllow(exception.getSupportedHttpMethods());
        return new ResponseEntity<>(response.getBody(),headers,HttpStatus.METHOD_NOT_ALLOWED);
    }

    @ExceptionHandler({
        org.springframework.web.servlet.resource.NoResourceFoundException.class,
        org.springframework.web.servlet.NoHandlerFoundException.class
    })
    ResponseEntity<ApiErrorResponse> unknownRoute(Exception exception) {
        return error(HttpStatus.NOT_FOUND,"NOT_FOUND",null,null,"No endpoint matches this path");
    }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiErrorResponse> invalidParameter(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException exception) {
        String type=exception.getRequiredType()==null?"supported value":exception.getRequiredType().getSimpleName();
        return invalidField("INVALID_PARAMETER", exception.getName(), "Invalid parameter '"+exception.getName()+"': expected "+type);
    }
    @ExceptionHandler(org.springframework.web.bind.MissingServletRequestParameterException.class)
    ResponseEntity<ApiErrorResponse> missingParameter(org.springframework.web.bind.MissingServletRequestParameterException exception) {
        return invalidField("MISSING_PARAMETER", exception.getParameterName(), "Missing parameter '"+exception.getParameterName()+"'");
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ResponseEntity<ApiErrorResponse> unreadableBody(org.springframework.http.converter.HttpMessageNotReadableException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause())
            if (cause.getClass() == IllegalArgumentException.class && String.valueOf(cause.getMessage()).startsWith("Unknown field: "))
                return error(HttpStatus.BAD_REQUEST,"VALIDATION",null,null,cause.getMessage());
        return error(HttpStatus.BAD_REQUEST,"VALIDATION",null,null,"Request JSON is malformed or a field has an invalid type/date/enum value");
    }

    @ExceptionHandler(IngestionExecutionException.class)
    ResponseEntity<ApiErrorResponse> ingestionFailure(IngestionExecutionException exception) {
        LOGGER.error(
                "Ingestion execution failure: runId={}, category={}, upstreamStatus={}, message={}",
                exception.runId(),
                exception.category(),
                exception.upstreamStatus(),
                exception.getMessage(),
                exception);
        return error(
                resolveUpstreamStatus(exception.upstreamStatus(), exception.category()),
                exception.category().name(),
                exception.runId(),
                exception.upstreamStatus(),
                exception.getMessage());
    }

    @ExceptionHandler(ExternalFetchException.class)
    ResponseEntity<ApiErrorResponse> externalFailure(ExternalFetchException exception) {
        LOGGER.error(
                "External fetch failure: category={}, upstreamStatus={}, message={}",
                exception.category(),
                exception.upstreamStatus(),
                exception.getMessage(),
                exception);
        return error(
                resolveUpstreamStatus(exception.upstreamStatus(), exception.category()),
                exception.category().name(),
                null,
                exception.upstreamStatus(),
                exception.getMessage());
    }

    /** A write to a closed connection, typically an event stream, leaves no one to answer. Other I/O errors stay errors. */
    @ExceptionHandler(IOException.class)
    ResponseEntity<ApiErrorResponse> ioFailure(IOException exception, HttpServletResponse response) {
        boolean startedStream = response.isCommitted() && response.getContentType() != null
                && response.getContentType().startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        if (startedStream || exception instanceof AsyncRequestNotUsableException || exception instanceof ClientAbortException) {
            LOGGER.debug("Client disconnected: {}", exception.getMessage());
            return null;
        }
        return unhandledFailure(exception);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiErrorResponse> unhandledFailure(Exception exception) {
        if (isDatabaseTimeout(exception)) {
            LOGGER.warn("Database query timed out");
            return error(HttpStatus.SERVICE_UNAVAILABLE, "DB_TIMEOUT", null, null,
                    "Database query timed out. Please retry or reduce the page size.");
        }
        LOGGER.error("Unhandled internal server exception: {}", exception.getMessage(), exception);
        return error(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                null,
                null,
                "An internal error occurred. Please try again later.");
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    ResponseEntity<ApiErrorResponse> explicitStatus(org.springframework.web.server.ResponseStatusException exception) {
        return error(HttpStatus.valueOf(exception.getStatusCode().value()), "REQUEST_STATE", null, null,
                exception.getReason() == null ? "Request state conflict" : exception.getReason());
    }

    private static boolean isDatabaseTimeout(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof QueryTimeoutException
                    || cause instanceof jakarta.persistence.QueryTimeoutException
                    || cause instanceof org.hibernate.QueryTimeoutException
                    || cause instanceof SQLTimeoutException
                    || cause instanceof SQLException sql && "57014".equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    /** Never expose a successful or unknown upstream code as an error response. */
    private static HttpStatus resolveUpstreamStatus(
            Integer upstreamStatus, ExternalErrorCategory category) {
        HttpStatus status = upstreamStatus == null ? null : HttpStatus.resolve(upstreamStatus);
        if (category == ExternalErrorCategory.RATE_LIMIT
                && status == HttpStatus.TOO_MANY_REQUESTS) {
            return status;
        }
        return HttpStatus.BAD_GATEWAY;
    }

    private static ResponseEntity<ApiErrorResponse> error(
            HttpStatus status,
            String category,
            UUID runId,
            Integer upstreamStatus,
            String message) {
        return ResponseEntity.status(status)
                .body(
                        new ApiErrorResponse(
                                Instant.now(), category, runId, upstreamStatus, message));
    }
}
