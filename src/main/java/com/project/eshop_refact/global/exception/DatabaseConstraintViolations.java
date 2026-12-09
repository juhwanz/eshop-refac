package com.project.eshop_refact.global.exception;

import org.hibernate.exception.ConstraintViolationException;

import java.sql.SQLException;

public final class DatabaseConstraintViolations {

    private static final int MARIADB_DUPLICATE_ENTRY = 1062;

    private DatabaseConstraintViolations() {
    }

    public static boolean isUniqueViolation(Throwable exception) {
        ConstraintViolationException violation = findConstraintViolation(exception);
        return (violation != null && violation.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE)
                || hasSqlErrorCode(exception, MARIADB_DUPLICATE_ENTRY);
    }

    static ConstraintViolationException findConstraintViolation(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return violation;
            }
        }
        return null;
    }

    static boolean hasSqlErrorCode(Throwable exception, int errorCode) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException && sqlException.getErrorCode() == errorCode) {
                return true;
            }
        }
        return false;
    }
}
