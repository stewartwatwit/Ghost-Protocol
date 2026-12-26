package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.auth.User;
import com.ghostprotocol.backend.auth.UserRepository;
import com.ghostprotocol.backend.auth.UserStatus;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sync in, HTTP out: runs a real GuardianSyncService.sync (WireMock standing
 * in for bungie.net, real repositories on H2), then reads the result through
 * GET /api/guardian/profile. Fixtures are handwritten with made-up IDs in the
 * shape of Bungie's published schema, including fields the app ignores.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class GuardianSyncToProfileTest {

    private static final int XBOX = 1;
    private static final int PSN = 2;
    private static final int STEAM = 3;

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void bungieBaseUrl(DynamicPropertyRegistry registry) {
        registry.add("bungie.base-url", wireMock::baseUrl);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GuardianSyncService guardianSyncService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private LinkedDestinyAccountRepository accountRepository;

    @Autowired
    private CharacterRepository characterRepository;

    private User userA;
    private User userB;

    @BeforeEach
    void setUp() {
        characterRepository.deleteAll();
        accountRepository.deleteAll();
        userRepository.deleteAll();
        userA = saveUser("10000001");
        userB = saveUser("10000002");
    }

    @Test
    void crossSavedUserSeesMainAccountFirstAndOverriddenAccountWithoutCharacters() throws Exception {
        stubLinkedProfiles(userA, overriddenCard("psn-a", PSN, STEAM), mainCard("steam-a", STEAM, "3, 2"));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1), character("titan-a", 0)));

        sync(userA);

        profileOf(userA)
                .andExpect(jsonPath("$.linkedAccounts.length()").value(2))
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("steam-a"))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true))
                .andExpect(jsonPath("$.linkedAccounts[0].charactersComponentStatus").value("present"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(2))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[?(@.destinyCharacterId=='hunter-a')].classType")
                        .value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[?(@.destinyCharacterId=='titan-a')].classType")
                        .value(0))
                .andExpect(jsonPath("$.linkedAccounts[1].destinyMembershipId").value("psn-a"))
                .andExpect(jsonPath("$.linkedAccounts[1].primary").value(false))
                .andExpect(jsonPath("$.linkedAccounts[1].charactersComponentStatus").value("unknown"))
                .andExpect(jsonPath("$.linkedAccounts[1].characters.length()").value(0));
    }

    @Test
    void changingMainAccountShowsNewCharactersAndDropsTheOldOnes() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("steam-hunter", 1)));
        sync(userA);

        stubLinkedProfiles(userA, overriddenCard("steam-a", STEAM, PSN), mainCard("psn-a", PSN, "2, 3"));
        stubProfile("psn-a", PSN, withCharacters(character("psn-warlock", 2)));
        sync(userA);

        profileOf(userA)
                .andExpect(jsonPath("$.linkedAccounts.length()").value(2))
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("psn-a"))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true))
                .andExpect(jsonPath("$.linkedAccounts[0].charactersComponentStatus").value("present"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("psn-warlock"))
                .andExpect(jsonPath("$.linkedAccounts[1].destinyMembershipId").value("steam-a"))
                .andExpect(jsonPath("$.linkedAccounts[1].primary").value(false))
                .andExpect(jsonPath("$.linkedAccounts[1].charactersComponentStatus").value("unknown"))
                .andExpect(jsonPath("$.linkedAccounts[1].characters.length()").value(0));
    }

    @Test
    void charactersWithheldOnALaterSyncAreReportedAbsentAndKept() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1)));
        sync(userA);

        stubProfile("steam-a", STEAM, "{ \"privacy\": 2 }");
        sync(userA);

        profileOf(userA)
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("steam-a"))
                .andExpect(jsonPath("$.linkedAccounts[0].charactersComponentStatus").value("absent"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("hunter-a"));
    }

    @Test
    void twoSyncedUsersEachSeeOnlyTheirOwnAccountsAndCharacters() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1)));
        stubLinkedProfiles(userB, mainCard("xbox-b", XBOX, "1, 3"), overriddenCard("steam-b", STEAM, XBOX));
        stubProfile("xbox-b", XBOX, withCharacters(character("titan-b", 0)));

        sync(userA);
        sync(userB);

        expectOnlySteamAAndPsnA(profileOf(userA));
        profileOf(userB)
                .andExpect(jsonPath("$.linkedAccounts.length()").value(2))
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("xbox-b"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("titan-b"))
                .andExpect(jsonPath("$.linkedAccounts[1].destinyMembershipId").value("steam-b"))
                .andExpect(jsonPath("$.linkedAccounts[1].characters.length()").value(0));
    }

    @Test
    void syncClaimingAnotherUsersAccountFailsAndSavesNothing() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1)));
        sync(userA);
        String profileBefore = profileOf(userA).andReturn().getResponse().getContentAsString();

        stubLinkedProfiles(userB, mainCard("xbox-b", XBOX, "1, 3"), overriddenCard("steam-a", STEAM, XBOX));
        stubProfile("xbox-b", XBOX, withCharacters(character("titan-b", 0)));

        assertThatThrownBy(() -> sync(userB)).isInstanceOf(GuardianAccountConflictException.class);

        profileOf(userB).andExpect(jsonPath("$.linkedAccounts.length()").value(0));
        expectOnlySteamAAndPsnA(profileOf(userA))
                .andExpect(content().json(profileBefore, true));
    }

    @Test
    void saveFailingPartwayLeavesNothingBehind() {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3"));
        // The second character has no characterId, so the database rejects it after the first is written.
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1), "\"no-id\": { \"classType\": 0 }"));

        assertThatThrownBy(() -> sync(userA)).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(characterRepository.findAll()).isEmpty();
        assertThat(accountRepository.findByUserId(userA.getId())).isEmpty();
    }

    @Test
    void twoUnflaggedAccountsBecomingOneLeavesTheRemainingOneAsMainWithItsCharacters() throws Exception {
        stubLinkedProfiles(userA, unflaggedCard("xbox-a", XBOX), unflaggedCard("steam-a", STEAM));
        sync(userA);

        stubLinkedProfiles(userA, unflaggedCard("steam-a", STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1)));
        sync(userA);

        profileOf(userA)
                .andExpect(jsonPath("$.linkedAccounts.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("steam-a"))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("hunter-a"));
    }

    @Test
    void removedMainAccountTakesItsCharactersWithIt() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1), character("titan-a", 0)));
        sync(userA);

        stubLinkedProfiles(userA, unflaggedCard("psn-a", PSN));
        stubProfile("psn-a", PSN, withCharacters(character("psn-warlock", 2)));
        sync(userA);

        profileOf(userA)
                .andExpect(jsonPath("$.linkedAccounts.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("psn-a"))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("psn-warlock"));
        assertThat(characterRepository.findAll())
                .extracting(Character::getDestinyCharacterId)
                .containsExactly("psn-warlock");
    }

    @Test
    void accountMissingFromADifferentPairIsRemovedEvenWithNoMain() throws Exception {
        stubLinkedProfiles(userA, unflaggedCard("xbox-a", XBOX), unflaggedCard("steam-a", STEAM));
        sync(userA);

        stubLinkedProfiles(userA, unflaggedCard("steam-a", STEAM), unflaggedCard("psn-a", PSN));
        sync(userA);

        profileOf(userA)
                .andExpect(jsonPath("$.linkedAccounts.length()").value(2))
                .andExpect(jsonPath("$.linkedAccounts[*].destinyMembershipId",
                        containsInAnyOrder("steam-a", "psn-a")))
                .andExpect(jsonPath("$.linkedAccounts[*].primary", everyItem(is(false))));
    }

    @Test
    void oneUsersSyncNeverRemovesAnotherUsersAccounts() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1)));
        stubLinkedProfiles(userB, mainCard("xbox-b", XBOX, "1, 3"), overriddenCard("steam-b", STEAM, XBOX));
        stubProfile("xbox-b", XBOX, withCharacters(character("titan-b", 0)));
        sync(userA);
        sync(userB);
        String userBProfileBefore = profileOf(userB).andReturn().getResponse().getContentAsString();

        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3"));
        sync(userA);

        profileOf(userA).andExpect(jsonPath("$.linkedAccounts.length()").value(1));
        profileOf(userB)
                .andExpect(jsonPath("$.linkedAccounts.length()").value(2))
                .andExpect(content().json(userBProfileBefore, true));
    }

    @Test
    void syncHittingAnotherUsersAccountDeletesNothing() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1)));
        stubLinkedProfiles(userB, mainCard("xbox-b", XBOX, "1"));
        stubProfile("xbox-b", XBOX, withCharacters(character("titan-b", 0)));
        sync(userA);
        sync(userB);
        String profileBefore = profileOf(userA).andReturn().getResponse().getContentAsString();

        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3"), unflaggedCard("xbox-b", XBOX));

        assertThatThrownBy(() -> sync(userA)).isInstanceOf(GuardianAccountConflictException.class);

        expectOnlySteamAAndPsnA(profileOf(userA))
                .andExpect(content().json(profileBefore, true));
    }

    @Test
    void zeroCardsKeepsEverythingSaved() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1)));
        sync(userA);
        String profileBefore = profileOf(userA).andReturn().getResponse().getContentAsString();

        stubLinkedProfiles(userA, List.of(erroredProfile("steam-a", STEAM)));
        sync(userA);

        expectOnlySteamAAndPsnA(profileOf(userA))
                .andExpect(content().json(profileBefore, true));
    }

    @Test
    void erroredMainAccountKeepsItsRowMainStatusAndCharacters() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1)));
        sync(userA);

        stubLinkedProfiles(userA, List.of(erroredProfile("steam-a", STEAM)), overriddenCard("psn-a", PSN, STEAM));
        sync(userA);

        expectOnlySteamAAndPsnA(profileOf(userA))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true))
                .andExpect(jsonPath("$.linkedAccounts[0].charactersComponentStatus").value("present"));
        wireMock.verify(1, getRequestedFor(urlPathEqualTo("/Platform/Destiny2/3/Profile/steam-a/")));
    }

    @Test
    void erroredUnflaggedAccountIsKeptAndTheOtherCardDoesNotBecomeMain() throws Exception {
        stubLinkedProfiles(userA, unflaggedCard("xbox-a", XBOX));
        stubProfile("xbox-a", XBOX, withCharacters(character("xbox-titan", 0)));
        sync(userA);
        stubLinkedProfiles(userA, unflaggedCard("xbox-a", XBOX), unflaggedCard("steam-a", STEAM));
        sync(userA);

        stubLinkedProfiles(userA, List.of(erroredProfile("xbox-a", XBOX)), unflaggedCard("steam-a", STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("steam-hunter", 1)));
        sync(userA);

        profileOf(userA)
                .andExpect(jsonPath("$.linkedAccounts.length()").value(2))
                .andExpect(jsonPath("$.linkedAccounts[*].primary", everyItem(is(false))))
                .andExpect(jsonPath(
                        "$.linkedAccounts[?(@.destinyMembershipId=='xbox-a')].characters[*].destinyCharacterId")
                        .value(contains("xbox-titan")));
        wireMock.verify(0, getRequestedFor(urlPathEqualTo("/Platform/Destiny2/3/Profile/steam-a/")));
    }

    @Test
    void newlyFlaggedMainWinsOverAnErroredOldMain() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("steam-hunter", 1)));
        sync(userA);

        stubLinkedProfiles(userA, List.of(erroredProfile("steam-a", STEAM)), mainCard("psn-a", PSN, "2, 3"));
        stubProfile("psn-a", PSN, withCharacters(character("psn-warlock", 2)));
        sync(userA);

        profileOf(userA)
                .andExpect(jsonPath("$.linkedAccounts.length()").value(2))
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("psn-a"))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("psn-warlock"))
                .andExpect(jsonPath("$.linkedAccounts[1].destinyMembershipId").value("steam-a"))
                .andExpect(jsonPath("$.linkedAccounts[1].primary").value(false));
    }

    @Test
    void erroredEntryWithoutAnIdDeletesNoAccounts() throws Exception {
        stubLinkedProfiles(userA, mainCard("steam-a", STEAM, "3, 2"), overriddenCard("psn-a", PSN, STEAM));
        stubProfile("steam-a", STEAM, withCharacters(character("hunter-a", 1)));
        sync(userA);

        stubLinkedProfiles(userA, List.of(erroredProfileWithInfoCard("{ \"membershipType\": 2 }")),
                mainCard("steam-a", STEAM, "3"));
        sync(userA);

        expectOnlySteamAAndPsnA(profileOf(userA))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true));
    }

    private static ResultActions expectOnlySteamAAndPsnA(ResultActions profile) throws Exception {
        return profile
                .andExpect(jsonPath("$.linkedAccounts.length()").value(2))
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("steam-a"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("hunter-a"))
                .andExpect(jsonPath("$.linkedAccounts[1].destinyMembershipId").value("psn-a"))
                .andExpect(jsonPath("$.linkedAccounts[1].characters.length()").value(0));
    }

    private void sync(User user) {
        guardianSyncService.sync(user, "the-access-token");
    }

    private ResultActions profileOf(User user) throws Exception {
        return mockMvc.perform(get("/api/guardian/profile")
                        .with(authentication(UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()))))
                .andExpect(status().isOk());
    }

    private User saveUser(String bungieMembershipId) {
        User user = new User();
        user.setBungieMembershipId(bungieMembershipId);
        user.setStatus(UserStatus.active);
        return userRepository.save(user);
    }

    private static void stubLinkedProfiles(User user, String... cards) {
        stubLinkedProfiles(user, List.of(), cards);
    }

    private static void stubLinkedProfiles(User user, List<String> erroredProfiles, String... cards) {
        stubBungie("/Platform/Destiny2/254/Profile/" + user.getBungieMembershipId()
                + "/LinkedProfiles/?getAllMemberships=true", """
                {
                  "profiles": [ %s ],
                  "bnetMembership": {
                    "supplementalDisplayName": "TestGuardian#0001",
                    "iconPath": "/img/profile/avatars/default_avatar.gif",
                    "crossSaveOverride": 0,
                    "isPublic": false,
                    "membershipType": 254,
                    "membershipId": "%s",
                    "displayName": "TestGuardian"
                  },
                  "profilesWithErrors": [ %s ]
                }
                """.formatted(String.join(",", cards), user.getBungieMembershipId(),
                String.join(",", erroredProfiles)));
    }

    private static void stubProfile(String destinyMembershipId, int membershipType, String charactersComponent) {
        stubBungie("/Platform/Destiny2/" + membershipType + "/Profile/" + destinyMembershipId + "/?components=200", """
                {
                  "responseMintedTimestamp": "2026-12-01T00:00:00Z",
                  "secondaryComponentsMintedTimestamp": "2026-12-01T00:00:00Z",
                  "characters": %s
                }
                """.formatted(charactersComponent));
    }

    private static void stubBungie(String url, String response) {
        wireMock.stubFor(WireMock.get(urlEqualTo(url)).willReturn(okJson("""
                {
                  "Response": %s,
                  "ErrorCode": 1,
                  "ThrottleSeconds": 0,
                  "ErrorStatus": "Success",
                  "Message": "Ok",
                  "MessageData": {}
                }
                """.formatted(response))));
    }

    private static String mainCard(String membershipId, int membershipType, String applicableMembershipTypes) {
        return card(membershipId, membershipType, true, false, membershipType, applicableMembershipTypes);
    }

    private static String overriddenCard(String membershipId, int membershipType, int overridingType) {
        return card(membershipId, membershipType, false, true, overridingType, "");
    }

    /** A platform with no cross-save: neither flagged main nor overridden. */
    private static String unflaggedCard(String membershipId, int membershipType) {
        return card(membershipId, membershipType, false, false, 0, String.valueOf(membershipType));
    }

    private static String card(String membershipId, int membershipType, boolean main, boolean overridden,
            int crossSaveOverride, String applicableMembershipTypes) {
        return """
                {
                  "dateLastPlayed": "2026-11-30T20:00:00Z",
                  "isOverridden": %s,
                  "isCrossSavePrimary": %s,
                  "crossSaveOverride": %d,
                  "applicableMembershipTypes": [%s],
                  "isPublic": true,
                  "membershipType": %d,
                  "membershipId": "%s",
                  "displayName": "TestGuardian",
                  "bungieGlobalDisplayName": "TestGuardian",
                  "bungieGlobalDisplayNameCode": 1
                }
                """.formatted(overridden, main, crossSaveOverride, applicableMembershipTypes, membershipType, membershipId);
    }

    /** A DestinyErrorProfile: an account Bungie believes is valid but couldn't load. */
    private static String erroredProfile(String membershipId, int membershipType) {
        return erroredProfileWithInfoCard("""
                {
                  "crossSaveOverride": 0,
                  "isPublic": true,
                  "membershipType": %d,
                  "membershipId": "%s",
                  "displayName": "TestGuardian"
                }
                """.formatted(membershipType, membershipId));
    }

    private static String erroredProfileWithInfoCard(String infoCard) {
        return """
                {
                  "errorCode": 1601,
                  "infoCard": %s
                }
                """.formatted(infoCard);
    }

    /** privacy 2 alongside data is what M0's proof of concept saw on a component Bungie did return. */
    private static String withCharacters(String... characters) {
        return "{ \"data\": { " + String.join(",", characters) + " }, \"privacy\": 2 }";
    }

    private static String character(String characterId, int classType) {
        return """
                "%1$s": {
                  "characterId": "%1$s",
                  "dateLastPlayed": "2026-11-30T20:00:00Z",
                  "minutesPlayedThisSession": "45",
                  "minutesPlayedTotal": "12345",
                  "light": 2010,
                  "stats": { "1935470627": 2010 },
                  "raceType": 0,
                  "classType": %2$d,
                  "genderType": 1,
                  "emblemPath": "/common/destiny2_content/icons/test.jpg",
                  "emblemBackgroundPath": "/common/destiny2_content/icons/test_bg.jpg",
                  "emblemHash": 1000000001,
                  "baseCharacterLevel": 50,
                  "percentToNextLevel": 0.0
                }
                """.formatted(characterId, classType);
    }
}
