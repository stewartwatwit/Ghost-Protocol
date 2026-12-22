package com.ghostprotocol.backend.bungie;

/**
 * A Bungie request that gave no usable reply. Each value is null when the
 * reply didn't carry it (e.g. a timeout has none). Never holds the token.
 */
public class BungieApiException extends RuntimeException {

    private final Integer httpStatus;
    private final Integer errorCode;
    private final Integer throttleSeconds;

    BungieApiException(String reason, Integer httpStatus, Integer errorCode, Integer throttleSeconds,
            Throwable cause) {
        super(reason + " (HTTP status " + httpStatus + ", Bungie error code " + errorCode
                + ", throttle seconds " + throttleSeconds + ")", cause);
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
        this.throttleSeconds = throttleSeconds;
    }

    public Integer httpStatus() {
        return httpStatus;
    }

    public Integer errorCode() {
        return errorCode;
    }

    public Integer throttleSeconds() {
        return throttleSeconds;
    }
}
