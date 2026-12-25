package com.warehousecube.ui.state;

/** A failure the backend reported ({@code ok: false}) or a failure to reach it. The message is for the user. */
public final class ApiError extends RuntimeException {
    private final String method;

    public ApiError(String method, String message) {
        super(message);
        this.method = method;
    }

    /** The method of the contract that failed. */
    public String method() {
        return method;
    }
}
