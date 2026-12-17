package com.documind.ai;

import com.google.genai.errors.ApiException;

/** A failure talking to the embedding or answer model, classified for the API layer. */
public class AiServiceException extends RuntimeException {

    public enum Kind { RATE_LIMITED, AUTHENTICATION, MODEL_NOT_FOUND, BAD_REQUEST, UNAVAILABLE, BLOCKED, INVALID_RESPONSE }

    private final Kind kind;

    public AiServiceException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public AiServiceException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    static AiServiceException from(ApiException e, String model, String location) {
        int code = e.code();
        if (code == 429) {
            return new AiServiceException(Kind.RATE_LIMITED,
                    "The AI service is rate limiting requests. Wait a moment and try again.", e);
        }
        if (code == 401 || code == 403) {
            return new AiServiceException(Kind.AUTHENTICATION,
                    "Access to the AI service was denied. Check your Google Cloud credentials "
                            + "and that the Vertex AI API is enabled for the project.", e);
        }
        if (code == 404) {
            return new AiServiceException(Kind.MODEL_NOT_FOUND,
                    "Model '" + model + "' is not available in location '" + location
                            + "'. It may have been retired; point the model setting at a current model.", e);
        }
        if (code >= 400 && code < 500) {
            return new AiServiceException(Kind.BAD_REQUEST,
                    "The AI service rejected the request: " + e.message(), e);
        }
        return new AiServiceException(Kind.UNAVAILABLE,
                "The AI service is temporarily unavailable (HTTP " + code + ").", e);
    }
}
