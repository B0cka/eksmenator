package com.B0cka.hints.ai;

import lombok.Getter;

@Getter
public class ModelCallException extends RuntimeException {

    private final int statusCode;
    private final boolean retryable;

    public ModelCallException(String message, int statusCode, boolean retryable, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.retryable = retryable;
    }

    public static boolean isRetryableStatus(int code) {
        return code == 408 || code == 425 || code == 429 || code >= 500;
    }
}
