package com.ghostprotocol.backend.bungie;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Instant;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * Proves the Bungie integration on its own, with no guardian-module wiring
 * (M3 step 1, ticket 01): WireMock stands in for bungie.net so the real
 * client code runs for real, per Current Spec's Testing Decisions.
 */
class BungieProfileClientTest {

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private final BungieProfileClient client = new BungieProfileClient(wireMock.baseUrl(), "test-api-key");

    @Test
    void getLinkedProfilesRequestsBungieNextAndMapsEveryCard() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/254/Profile/111111/LinkedProfiles/?getAllMemberships=true"))
                .withHeader("X-API-Key", equalTo("test-api-key"))
                .withHeader("Authorization", equalTo("Bearer the-access-token"))
                .willReturn(okJson("""
                        {
                          "ErrorCode": 1,
                          "Response": {
                            "profiles": [
                              {
                                "membershipId": "222222",
                                "membershipType": 3,
                                "isCrossSavePrimary": true,
                                "isOverridden": false,
                                "crossSaveOverride": 3,
                                "applicableMembershipTypes": [3, 2]
                              },
                              {
                                "membershipId": "333333",
                                "membershipType": 2,
                                "isCrossSavePrimary": false,
                                "isOverridden": true,
                                "crossSaveOverride": 3,
                                "applicableMembershipTypes": []
                              }
                            ]
                          }
                        }
                        """)));

        List<LinkedProfileCard> cards = client.getLinkedProfiles("111111", "the-access-token").cards();

        assertThat(cards).containsExactly(
                new LinkedProfileCard("222222", 3, true, false, 3, List.of(3, 2)),
                new LinkedProfileCard("333333", 2, false, true, 3, List.of()));
    }

    @Test
    void getLinkedProfilesAsksForAllMemberships() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/254/Profile/111111/LinkedProfiles/?getAllMemberships=true"))
                .willReturn(okJson("{ \"ErrorCode\": 1, \"Response\": { \"profiles\": [] } }")));

        client.getLinkedProfiles("111111", "the-access-token");

        wireMock.verify(getRequestedFor(
                urlEqualTo("/Platform/Destiny2/254/Profile/111111/LinkedProfiles/?getAllMemberships=true")));
    }

    @Test
    void getLinkedProfilesWithNoCardsReturnsEmptyList() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/254/Profile/111111/LinkedProfiles/?getAllMemberships=true"))
                .willReturn(okJson("""
                        { "ErrorCode": 1, "Response": { "profiles": [] } }
                        """)));

        List<LinkedProfileCard> cards = client.getLinkedProfiles("111111", "the-access-token").cards();

        assertThat(cards).isEmpty();
    }

    @Test
    void getLinkedProfilesWithAnErrorCodeThrows() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/254/Profile/111111/LinkedProfiles/?getAllMemberships=true"))
                .willReturn(okJson("{ \"ErrorCode\": 5, \"ThrottleSeconds\": 0 }")));

        assertThatExceptionOfType(BungieApiException.class)
                .isThrownBy(() -> client.getLinkedProfiles("111111", "the-access-token"))
                .satisfies(e -> assertThat(e.errorCode()).isEqualTo(5));
    }

    @Test
    void fetchProfileRequestsComponents200AndMapsEveryCharacter() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/3/Profile/222222/?components=200"))
                .withHeader("X-API-Key", equalTo("test-api-key"))
                .withHeader("Authorization", equalTo("Bearer the-access-token"))
                .willReturn(okJson("""
                        {
                          "ErrorCode": 1,
                          "Response": {
                            "characters": {
                              "data": {
                                "999888": {
                                  "characterId": "999888",
                                  "classType": 1,
                                  "raceType": 0,
                                  "genderType": 1,
                                  "light": 1810,
                                  "dateLastPlayed": "2026-11-20T12:34:56Z",
                                  "minutesPlayedTotal": "92676",
                                  "emblemPath": "/common/destiny2_content/icons/abc123.jpg"
                                }
                              }
                            },
                            "responseMintedTimestamp": "2026-12-01T00:00:00Z"
                          }
                        }
                        """)));

        ProfileSnapshot profile = client.fetchProfile("222222", 3, "the-access-token");

        assertThat(profile.responseMintedTimestamp()).isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
        assertThat(profile.characters()).containsExactly(new CharacterSnapshot(
                "999888", 1, 0, 1, 1810,
                Instant.parse("2026-11-20T12:34:56Z"), 92676,
                "/common/destiny2_content/icons/abc123.jpg"));
    }

    @Test
    void fetchProfileWithUnparsableMinutesPlayedTotalReturnsNullInstead() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/3/Profile/222222/?components=200"))
                .willReturn(okJson("""
                        {
                          "ErrorCode": 1,
                          "Response": {
                            "characters": {
                              "data": {
                                "999888": {
                                  "characterId": "999888",
                                  "minutesPlayedTotal": "not-a-number"
                                }
                              }
                            },
                            "responseMintedTimestamp": "2026-12-01T00:00:00Z"
                          }
                        }
                        """)));

        ProfileSnapshot profile = client.fetchProfile("222222", 3, "the-access-token");

        assertThat(profile.characters()).hasSize(1);
        assertThat(profile.characters().get(0).minutesPlayedTotal()).isNull();
    }

    @Test
    void fetchProfileWithNoCharactersComponentReturnsNull() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/3/Profile/222222/?components=200"))
                .willReturn(okJson("""
                        { "ErrorCode": 1, "Response": { "responseMintedTimestamp": "2026-12-01T00:00:00Z" } }
                        """)));

        ProfileSnapshot profile = client.fetchProfile("222222", 3, "the-access-token");

        assertThat(profile.characters()).isNull();
    }

    @Test
    void fetchProfileWithDisabledCharactersComponentReturnsNull() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/3/Profile/222222/?components=200"))
                .willReturn(okJson("""
                        {
                          "ErrorCode": 1,
                          "Response": {
                            "characters": { "disabled": true },
                            "responseMintedTimestamp": "2026-12-01T00:00:00Z"
                          }
                        }
                        """)));

        ProfileSnapshot profile = client.fetchProfile("222222", 3, "the-access-token");

        assertThat(profile.characters()).isNull();
    }

    @Test
    void fetchProfileWithCharactersComponentMissingItsDataReturnsNull() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/3/Profile/222222/?components=200"))
                .willReturn(okJson("""
                        {
                          "ErrorCode": 1,
                          "Response": {
                            "characters": { "privacy": 2 },
                            "responseMintedTimestamp": "2026-12-01T00:00:00Z"
                          }
                        }
                        """)));

        ProfileSnapshot profile = client.fetchProfile("222222", 3, "the-access-token");

        assertThat(profile.characters()).isNull();
    }

    @Test
    void fetchProfileWithAnErrorCodeThrows() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/3/Profile/222222/?components=200"))
                .willReturn(okJson("{ \"ErrorCode\": 1665, \"ThrottleSeconds\": 0 }")));

        assertThatExceptionOfType(BungieApiException.class)
                .isThrownBy(() -> client.fetchProfile("222222", 3, "the-access-token"))
                .satisfies(e -> assertThat(e.errorCode()).isEqualTo(1665));
    }

    @Test
    void fetchProfileWithNeitherErrorCodeNorResponseThrows() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/3/Profile/222222/?components=200"))
                .willReturn(okJson("{}")));

        assertThatExceptionOfType(BungieApiException.class)
                .isThrownBy(() -> client.fetchProfile("222222", 3, "the-access-token"));
    }

    @Test
    void fetchProfileWithConfirmedZeroCharactersReturnsEmptyNonNullList() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/3/Profile/222222/?components=200"))
                .willReturn(okJson("""
                        {
                          "ErrorCode": 1,
                          "Response": {
                            "characters": { "data": {} },
                            "responseMintedTimestamp": "2026-12-01T00:00:00Z"
                          }
                        }
                        """)));

        ProfileSnapshot profile = client.fetchProfile("222222", 3, "the-access-token");

        assertThat(profile.characters()).isNotNull().isEmpty();
    }

    @Test
    void bothCallsAttachBearerAuthorization() {
        wireMock.stubFor(get(urlEqualTo("/Platform/Destiny2/254/Profile/111111/LinkedProfiles/?getAllMemberships=true"))
                .willReturn(okJson("{ \"ErrorCode\": 1, \"Response\": { \"profiles\": [] } }")));

        client.getLinkedProfiles("111111", "the-access-token");

        wireMock.verify(getRequestedFor(
                        urlEqualTo("/Platform/Destiny2/254/Profile/111111/LinkedProfiles/?getAllMemberships=true"))
                .withHeader("Authorization", equalTo("Bearer the-access-token")));
    }
}
