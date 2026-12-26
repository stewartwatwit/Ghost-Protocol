package com.ghostprotocol.backend.activity;

/** Who a participant was, as the report showed them; stored as JSON. */
public record DestinyUserInfo(String membershipId, Integer membershipType, String displayName) {
}
