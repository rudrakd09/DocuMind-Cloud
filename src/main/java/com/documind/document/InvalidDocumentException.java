package com.documind.document;

/** The uploaded file cannot be indexed. The reason decides the HTTP status. */
public class InvalidDocumentException extends RuntimeException {

    public enum Reason { INVALID_NAME, NOT_PDF, ENCRYPTED, UNREADABLE, NO_TEXT, TOO_LARGE }

    private final Reason reason;

    public InvalidDocumentException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public InvalidDocumentException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
