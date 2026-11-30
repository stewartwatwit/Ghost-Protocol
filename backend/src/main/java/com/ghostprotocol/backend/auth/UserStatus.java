package com.ghostprotocol.backend.auth;

/**
 * Lowercase constant names so @Enumerated(EnumType.STRING) (which maps via
 * name(), not a custom value) serializes directly to app_user.status's
 * ('active', 'deactivated') CHECK constraint without a converter.
 */
public enum UserStatus {
    active,
    deactivated
}
