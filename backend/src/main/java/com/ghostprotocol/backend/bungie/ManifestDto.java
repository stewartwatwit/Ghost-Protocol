package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Map;

/** GetDestinyManifest's Response, reduced to what is read. Package-private by design. */
@JsonIgnoreProperties(ignoreUnknown = true)
record ManifestDto(String version, Map<String, String> jsonWorldContentPaths) {
}
