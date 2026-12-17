package com.documind.api;

import com.documind.ai.AiServiceException;
import com.documind.document.DocumentNotFoundException;
import com.documind.document.DuplicateDocumentException;
import com.documind.document.InvalidDocumentException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns failures into RFC 9457 problem responses. Every body has a human-readable
 * {@code detail} and a stable {@code code} the frontend can branch on.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final long configuredUploadLimit;

    public ApiExceptionHandler(@Value("${spring.servlet.multipart.max-file-size:1MB}") DataSize maxUpload) {
        this.configuredUploadLimit = maxUpload.toBytes();
    }

    @ExceptionHandler(InvalidDocumentException.class)
    ProblemDetail invalidDocument(InvalidDocumentException e) {
        HttpStatus status = switch (e.reason()) {
            case NOT_PDF -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
            case INVALID_NAME -> HttpStatus.BAD_REQUEST;
            case ENCRYPTED, UNREADABLE, NO_TEXT -> HttpStatus.UNPROCESSABLE_ENTITY;
        };
        return problem(status, e.getMessage(), e.reason().name());
    }

    @ExceptionHandler(DuplicateDocumentException.class)
    ProblemDetail duplicate(DuplicateDocumentException e) {
        ProblemDetail problem = problem(HttpStatus.CONFLICT, e.getMessage(), "DUPLICATE_DOCUMENT");
        problem.setProperty("existingDocumentId", e.existing().id());
        problem.setProperty("existingDocumentName", e.existing().name());
        return problem;
    }

    @ExceptionHandler(DocumentNotFoundException.class)
    ProblemDetail notFound(DocumentNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, e.getMessage(), "DOCUMENT_NOT_FOUND");
    }

    @ExceptionHandler(AiServiceException.class)
    ResponseEntity<ProblemDetail> aiFailure(AiServiceException e) {
        log.warn("AI service call failed ({}): {}", e.kind(), e.getMessage(), e.getCause());
        HttpStatus status = switch (e.kind()) {
            case RATE_LIMITED -> HttpStatus.SERVICE_UNAVAILABLE;
            case BLOCKED -> HttpStatus.UNPROCESSABLE_ENTITY;
            default -> HttpStatus.BAD_GATEWAY;
        };
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (e.kind() == AiServiceException.Kind.RATE_LIMITED) {
            response.header(HttpHeaders.RETRY_AFTER, "30");
        }
        return response.body(problem(status, e.getMessage(), "AI_" + e.kind().name()));
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail database(DataAccessException e) {
        log.error("Database operation failed", e);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "The database is unavailable. Try again shortly.", "DATABASE_UNAVAILABLE");
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        log.error("Unhandled error", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on the server.", "INTERNAL_ERROR");
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(error -> errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
        String detail = errors.isEmpty() ? "The request is invalid." : String.join(" ", errors.values());
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, detail, "VALIDATION_FAILED");
        problem.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(problem);
    }

    /** Gives the problems produced by Spring's built-in handlers the same {@code code} field. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem
                && (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
            HttpStatus status = HttpStatus.resolve(statusCode.value());
            problem.setProperty("code", status == null ? "ERROR" : status.name());
        }
        return response;
    }

    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        long limit = ex.getMaxUploadSize() > 0 ? ex.getMaxUploadSize() : configuredUploadLimit;
        String detail = limit > 0
                ? "The file is larger than the " + (limit / (1024 * 1024)) + " MB upload limit."
                : "The file is larger than the upload limit.";
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(problem(HttpStatus.PAYLOAD_TOO_LARGE, detail, "FILE_TOO_LARGE"));
    }

    private static ProblemDetail problem(HttpStatus status, String detail, String code) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }
}
