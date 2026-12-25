package com.ghostprotocol.backend.bungie;

/** The current manifest: its version, and where its English world-content file is. */
public record DestinyManifest(String version, String worldContentPath) {
}
