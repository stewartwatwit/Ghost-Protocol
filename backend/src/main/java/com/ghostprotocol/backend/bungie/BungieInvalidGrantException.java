package com.ghostprotocol.backend.bungie;

/** Bungie rejected a refresh attempt with error=invalid_grant: the refresh token itself is dead. */
public class BungieInvalidGrantException extends RuntimeException {

    public BungieInvalidGrantException(Throwable cause) {
        super("Bungie rejected the refresh token with invalid_grant", cause);
    }
}
