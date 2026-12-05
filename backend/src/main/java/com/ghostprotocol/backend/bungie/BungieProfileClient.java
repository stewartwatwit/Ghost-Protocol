package com.ghostprotocol.backend.bungie;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * The only component that speaks HTTP to bungie.net for Destiny profile
 * data. Built on Spring's RestClient per SYSTEM_ARCHITECTURE.md, the same
 * way as BungieOAuthClient, so the X-API-Key header has a single
 * attachment point.
 */
@Component
public class BungieProfileClient {

    private final RestClient restClient;
    private final String baseUrl;

    public BungieProfileClient(
            @Value("${bungie.base-url:https://www.bungie.net}") String baseUrl,
            @Value("${BUNGIE_API_KEY}") String apiKey) {
        this.baseUrl = baseUrl;
        this.restClient = RestClient.builder()
                .defaultHeader("X-API-Key", apiKey)
                .build();
    }

    /** membershipType is fixed to BungieNext (254) so cross-save resolution comes from the Bungie.net identity. */
    public List<LinkedProfileCard> getLinkedProfiles(String bungieMembershipId, String accessToken) {
        LinkedProfilesEnvelope envelope = restClient.get()
                .uri(baseUrl + "/Platform/Destiny2/254/Profile/" + bungieMembershipId + "/LinkedProfiles/")
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(LinkedProfilesEnvelope.class);

        List<LinkedProfilesEnvelope.ProfileDto> profiles = profilesOf(envelope);
        return profiles.stream()
                .map(dto -> new LinkedProfileCard(
                        dto.membershipId(),
                        dto.membershipType(),
                        dto.isCrossSavePrimary(),
                        dto.isOverridden(),
                        dto.crossSaveOverride(),
                        dto.applicableMembershipTypes() == null ? List.of() : dto.applicableMembershipTypes()))
                .toList();
    }

    public ProfileSnapshot fetchProfile(String destinyMembershipId, int membershipType, String accessToken) {
        ProfileEnvelope envelope = restClient.get()
                .uri(baseUrl + "/Platform/Destiny2/" + membershipType + "/Profile/" + destinyMembershipId
                        + "/?components=200")
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(ProfileEnvelope.class);

        ProfileEnvelope.ProfileResponseDto response = envelope.response();
        Map<String, ProfileEnvelope.CharacterDto> charactersData = charactersDataOf(response);

        List<CharacterSnapshot> characters = charactersData.values().stream()
                .map(dto -> new CharacterSnapshot(
                        dto.characterId(),
                        dto.classType(),
                        dto.raceType(),
                        dto.genderType(),
                        dto.light(),
                        dto.dateLastPlayed(),
                        parseMinutesPlayed(dto.minutesPlayedTotal()),
                        dto.emblemPath()))
                .toList();

        return new ProfileSnapshot(characters, response == null ? null : response.responseMintedTimestamp());
    }

    private static List<LinkedProfilesEnvelope.ProfileDto> profilesOf(LinkedProfilesEnvelope envelope) {
        if (envelope.response() == null || envelope.response().profiles() == null) {
            return List.of();
        }
        return envelope.response().profiles();
    }

    private static Map<String, ProfileEnvelope.CharacterDto> charactersDataOf(ProfileEnvelope.ProfileResponseDto response) {
        if (response == null || response.characters() == null || response.characters().data() == null) {
            return Map.of();
        }
        return response.characters().data();
    }

    private static Integer parseMinutesPlayed(String minutesPlayedTotal) {
        if (minutesPlayedTotal == null || minutesPlayedTotal.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(minutesPlayedTotal);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
