package com.hethongdata.taichinh.service.ingestion;

import com.hethongdata.taichinh.dto.admin.AdminJson;
import java.time.DateTimeException;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Tells data the pipeline refused from a failure of the system itself. Only this project's own refusal
 * messages are shown; driver and framework messages (SQL, parameters, class names) stay in the server log.
 */
public final class BuildFailure {
    private BuildFailure() {}

    public static boolean technical(Throwable failure) {
        return !(failure instanceof IllegalArgumentException || failure instanceof IllegalStateException
                || failure instanceof DateTimeException || failure instanceof ResponseStatusException);
    }

    /** A lock, deadlock or timeout says nothing about the data, so the same version may be built again. */
    public static boolean retryable(Throwable failure) {
        return failure instanceof TransientDataAccessException;
    }

    public static String describe(Throwable failure) {
        if (!technical(failure)) {
            String message = failure == null ? null : AdminJson.cleanText(failure.getMessage());
            return message == null || message.isBlank() ? "No error details available" : message;
        }
        if (failure instanceof DataIntegrityViolationException) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause())
                if (cause instanceof ConstraintViolationException violation && violation.getConstraintName() != null)
                    return "The database refused the data: constraint " + violation.getConstraintName();
            return "The database refused the data: a constraint was violated";
        }
        if (retryable(failure)) return "The database was busy or timed out; the operation can be retried";
        if (failure instanceof DataAccessException || failure instanceof TransactionException)
            return "The database operation failed";
        return "Internal processing error";
    }
}
