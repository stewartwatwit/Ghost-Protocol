package com.ghostprotocol.backend.bungie;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;

/**
 * The only component that speaks HTTP to bungie.net for Destiny profile
 * data. Built on Spring's RestClient per SYSTEM_ARCHITECTURE.md, the same
 * way as BungieOAuthClient, so the X-API-Key header has a single
 * attachment point.
 */
@Component
public class BungieProfileClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    private final RestClient restClient;
    private final String baseUrl;

    public BungieProfileClient(
            @Value("${bungie.base-url:https://www.bungie.net}") String baseUrl,
            @Value("${BUNGIE_API_KEY}") String apiKey) {
        this.baseUrl = baseUrl;
        // A hung Bungie request must not hold a background sync thread forever.
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader("X-API-Key", apiKey)
                .build();
    }

    /**
     * membershipType is fixed to BungieNext (254) so cross-save resolution
     * comes from the Bungie.net identity; getAllMemberships asks Bungie to
     * include memberships obscured by cross-save overrides.
     */
    public LinkedProfiles getLinkedProfiles(String bungieMembershipId, String accessToken) {
        LinkedProfilesEnvelope envelope = restClient.get()
                .uri(baseUrl + "/Platform/Destiny2/254/Profile/" + bungieMembershipId
                        + "/LinkedProfiles/?getAllMemberships=true")
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(LinkedProfilesEnvelope.class);

        LinkedProfilesEnvelope.LinkedProfilesResponseDto response = envelope.response();
        if (response == null || response.profiles() == null) {
            return new LinkedProfiles(List.of(), List.of(), false);
        }
        List<LinkedProfileCard> cards = response.profiles().stream()
                .map(dto -> new LinkedProfileCard(
                        dto.membershipId(),
                        dto.membershipType(),
                        dto.isCrossSavePrimary(),
                        dto.isOverridden(),
                        dto.crossSaveOverride(),
                        dto.applicableMembershipTypes() == null ? List.of() : dto.applicableMembershipTypes()))
                .toList();

        List<LinkedProfilesEnvelope.ErrorProfileDto> errored =
                response.profilesWithErrors() == null ? List.of() : response.profilesWithErrors();
        List<LinkedProfiles.ErroredAccount> erroredAccounts = errored.stream()
                .filter(BungieProfileClient::isIdentified)
                .map(dto -> new LinkedProfiles.ErroredAccount(
                        dto.infoCard().membershipId(), dto.infoCard().membershipType()))
                .toList();
        return new LinkedProfiles(cards, erroredAccounts, erroredAccounts.size() < errored.size());
    }

    public ProfileSnapshot fetchProfile(String destinyMembershipId, int membershipType, String accessToken) {
        ProfileEnvelope envelope = restClient.get()
                .uri(baseUrl + "/Platform/Destiny2/" + membershipType + "/Profile/" + destinyMembershipId
                        + "/?components=200")
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .body(ProfileEnvelope.class);

        ProfileEnvelope.ProfileResponseDto response = envelope.response();
        List<CharacterSnapshot> characters = charactersOf(response);

        return new ProfileSnapshot(characters, response == null ? null : response.responseMintedTimestamp());
    }

    /** Membership type 0 is BungieMembershipType.None, never a real platform. */
    private static boolean isIdentified(LinkedProfilesEnvelope.ErrorProfileDto dto) {
        LinkedProfilesEnvelope.InfoCardDto infoCard = dto.infoCard();
        return infoCard != null
                && infoCard.membershipId() != null && !infoCard.membershipId().isBlank()
                && infoCard.membershipType() != null && infoCard.membershipType() != 0;
    }

    /**
     * null means "Bungie withheld this data" (no Response, no characters
     * component, disabled == true, or a component without data); a non-null,
     * possibly-empty list means "confirmed" — ticket 01 of the
     * absent/privacy-gated-components work.
     */
    private static List<CharacterSnapshot> charactersOf(ProfileEnvelope.ProfileResponseDto response) {
        if (response == null || response.characters() == null) {
            return null;
        }
        ProfileEnvelope.CharactersComponentDto component = response.characters();
        if (Boolean.TRUE.equals(component.disabled()) || component.data() == null) {
            return null;
        }
        return component.data().values().stream()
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
