package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.auth.User;
import com.ghostprotocol.backend.auth.UserRepository;
import com.ghostprotocol.backend.auth.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Drives GET /api/guardian/profile at its HTTP boundary against the real
 * guardian repositories on H2, with the logged-in User set through
 * spring-security-test (M3 step 3's agreed seam).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties = "bungie.base-url=http://localhost:1") // required to wire the context; never called
class GuardianProfileControllerTest {

    private static final String PATH = "/api/guardian/profile";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private LinkedDestinyAccountRepository accountRepository;

    @Autowired
    private CharacterRepository characterRepository;

    @Autowired
    private GuardianSyncRepository syncRepository;

    private User userA;
    private User userB;

    @BeforeEach
    void setUp() {
        syncRepository.deleteAll();
        characterRepository.deleteAll();
        accountRepository.deleteAll();
        userRepository.deleteAll();
        userA = saveUser("A-bungie");
        userB = saveUser("B-bungie");
    }

    @Test
    void noSessionIsUnauthorized() throws Exception {
        mockMvc.perform(get(PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"error\":\"unauthorized\"}"));
    }

    @Test
    void userWithNoSyncRowGetsNullSync() throws Exception {
        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"sync\":null}"));
    }

    @Test
    void nothingSyncedReturnsEmptyLinkedAccounts() throws Exception {
        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linkedAccounts").isArray())
                .andExpect(jsonPath("$.linkedAccounts.length()").value(0));
    }

    @Test
    void returnsFullAccountShapeForTypicalSyncedUser() throws Exception {
        Instant synced = Instant.parse("2026-12-01T10:15:30Z");
        LinkedDestinyAccount account = saveAccount(userA, "4611686018400000001", 3, true, "present");
        account.setLastProfileSyncAt(synced);
        account.setOverridden(true);
        account.setCrossSaveOverrideType(3);
        account.setApplicableMembershipTypes(new Integer[]{3, 2});
        accountRepository.save(account);

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linkedAccounts.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].id").value(account.getId()))
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("4611686018400000001"))
                .andExpect(jsonPath("$.linkedAccounts[0].membershipType").value(3))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true))
                .andExpect(jsonPath("$.linkedAccounts[0].lastProfileSyncAt").value("2026-12-01T10:15:30Z"))
                .andExpect(jsonPath("$.linkedAccounts[0].charactersComponentStatus").value("present"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters").isArray())
                .andExpect(jsonPath("$.linkedAccounts[0].isOverridden").doesNotExist())
                .andExpect(jsonPath("$.linkedAccounts[0].overridden").doesNotExist())
                .andExpect(jsonPath("$.linkedAccounts[0].crossSaveOverrideType").doesNotExist())
                .andExpect(jsonPath("$.linkedAccounts[0].applicableMembershipTypes").doesNotExist())
                .andExpect(jsonPath("$.linkedAccounts[0].displayName").doesNotExist())
                .andExpect(jsonPath("$.linkedAccounts[0].needsReauth").doesNotExist());
    }

    @Test
    void mainAccountComesFirstThenTheRestById() throws Exception {
        LinkedDestinyAccount first = saveAccount(userA, "1", 1, false, "unknown");
        LinkedDestinyAccount main = saveAccount(userA, "2", 2, true, "unknown");
        LinkedDestinyAccount third = saveAccount(userA, "3", 3, false, "unknown");

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts[0].id").value(main.getId()))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true))
                .andExpect(jsonPath("$.linkedAccounts[1].id").value(first.getId()))
                .andExpect(jsonPath("$.linkedAccounts[1].primary").value(false))
                .andExpect(jsonPath("$.linkedAccounts[2].id").value(third.getId()))
                .andExpect(jsonPath("$.linkedAccounts[2].primary").value(false));
    }

    @Test
    void onlyReturnsTheLoggedInUsersAccounts() throws Exception {
        saveAccount(userA, "A-account", 3, true, "present");
        saveAccount(userB, "B-account", 3, true, "present");

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].destinyMembershipId").value("A-account"));
    }

    @Test
    void everyCharactersComponentStatusComesThroughUnchanged() throws Exception {
        saveAccount(userA, "1", 1, false, "present");
        saveAccount(userA, "2", 2, false, "absent");
        saveAccount(userA, "3", 3, false, "unknown");

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts[0].charactersComponentStatus").value("present"))
                .andExpect(jsonPath("$.linkedAccounts[1].charactersComponentStatus").value("absent"))
                .andExpect(jsonPath("$.linkedAccounts[2].charactersComponentStatus").value("unknown"));
    }

    @Test
    void singleFlaggedAccountIsPrimary() throws Exception {
        saveAccount(userA, "1", 1, true, "unknown");
        saveAccount(userA, "2", 2, false, "unknown");

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true))
                .andExpect(jsonPath("$.linkedAccounts[1].primary").value(false));
    }

    @Test
    void loneUnflaggedAccountIsPrimary() throws Exception {
        saveAccount(userA, "1", 1, false, "unknown");

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(true));
    }

    @Test
    void severalUnflaggedAccountsAreAllNotPrimaryButKeepTheirCharacters() throws Exception {
        LinkedDestinyAccount one = saveAccount(userA, "1", 1, false, "present");
        LinkedDestinyAccount two = saveAccount(userA, "2", 2, false, "present");
        saveCharacter(one, "char-one", null);
        saveCharacter(two, "char-two", null);

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts[0].primary").value(false))
                .andExpect(jsonPath("$.linkedAccounts[1].primary").value(false))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("char-one"))
                .andExpect(jsonPath("$.linkedAccounts[1].characters[0].destinyCharacterId").value("char-two"));
    }

    @Test
    void charactersCarryFullShapeNestedUnderTheirAccount() throws Exception {
        LinkedDestinyAccount account = saveAccount(userA, "1", 3, true, "present");
        LinkedDestinyAccount other = saveAccount(userA, "2", 2, false, "present");
        Character character = saveCharacter(account, "2305843009000000001", Instant.parse("2026-12-02T08:00:00Z"));
        character.setClassType(1);
        character.setRaceType(2);
        character.setGenderType(0);
        character.setLightLevel(2010);
        character.setMinutesPlayedTotal(12345);
        character.setEmblemPath("/common/emblem.jpg");
        character.setProfileMintedAt(Instant.parse("2026-12-03T09:00:00Z"));
        characterRepository.save(character);

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].id").value(character.getId()))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("2305843009000000001"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].classType").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].raceType").value(2))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].genderType").value(0))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].lightLevel").value(2010))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].minutesPlayedTotal").value(12345))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].lastPlayedAt").value("2026-12-02T08:00:00Z"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].emblemPath").value("/common/emblem.jpg"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].profileMintedAt").value("2026-12-03T09:00:00Z"))
                .andExpect(jsonPath("$.linkedAccounts[1].id").value(other.getId()))
                .andExpect(jsonPath("$.linkedAccounts[1].characters.length()").value(0));
    }

    @Test
    void charactersAreSortedNewestFirstWithNullsLast() throws Exception {
        LinkedDestinyAccount account = saveAccount(userA, "1", 3, true, "present");
        saveCharacter(account, "never-played", null);
        saveCharacter(account, "oldest", Instant.parse("2026-01-01T00:00:00Z"));
        saveCharacter(account, "newest", Instant.parse("2026-12-01T00:00:00Z"));
        saveCharacter(account, "middle", Instant.parse("2026-06-01T00:00:00Z"));

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("newest"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[1].destinyCharacterId").value("middle"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[2].destinyCharacterId").value("oldest"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[3].destinyCharacterId").value("never-played"));
    }

    @Test
    void confirmedZeroCharactersIsDistinguishableFromWithheld() throws Exception {
        saveAccount(userA, "1", 1, false, "present");
        saveAccount(userA, "2", 2, false, "absent");

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts[0].charactersComponentStatus").value("present"))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(0))
                .andExpect(jsonPath("$.linkedAccounts[1].charactersComponentStatus").value("absent"))
                .andExpect(jsonPath("$.linkedAccounts[1].characters.length()").value(0));
    }

    @Test
    void otherUsersCharactersNeverAppear() throws Exception {
        LinkedDestinyAccount mine = saveAccount(userA, "mine", 3, true, "present");
        LinkedDestinyAccount theirs = saveAccount(userB, "theirs", 3, true, "present");
        saveCharacter(mine, "my-char", null);
        saveCharacter(theirs, "their-char", null);

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.linkedAccounts.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters.length()").value(1))
                .andExpect(jsonPath("$.linkedAccounts[0].characters[0].destinyCharacterId").value("my-char"));
    }

    @Test
    void pendingSyncStartedUnderFiveMinutesAgoReadsAsPending() throws Exception {
        saveSync(userA, GuardianSyncStatus.pending, Instant.now().minus(Duration.ofMinutes(4)), null);

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.sync.status").value("pending"));
    }

    @Test
    void pendingSyncFiveOrMoreMinutesOldReadsAsFailedWithNoFinishTime() throws Exception {
        saveSync(userA, GuardianSyncStatus.pending, Instant.now().minus(Duration.ofMinutes(5)), null);

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(jsonPath("$.sync.status").value("failed"))
                .andExpect(jsonPath("$.sync.startedAt").isNotEmpty())
                .andExpect(jsonPath("$.sync.finishedAt").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void onlyTheLoggedInUsersSyncStateIsReturned() throws Exception {
        saveSync(userB, GuardianSyncStatus.succeeded, Instant.now().minusSeconds(60), Instant.now());

        mockMvc.perform(get(PATH).with(loggedInAs(userA)))
                .andExpect(content().json("{\"sync\":null}"));
    }

    private void saveSync(User user, GuardianSyncStatus status, Instant startedAt, Instant finishedAt) {
        GuardianSync sync = new GuardianSync();
        sync.setUserId(user.getId());
        sync.setStatus(status);
        sync.setStartedAt(startedAt);
        sync.setFinishedAt(finishedAt);
        syncRepository.save(sync);
    }

    private User saveUser(String bungieMembershipId) {
        User user = new User();
        user.setBungieMembershipId(bungieMembershipId);
        user.setStatus(UserStatus.active);
        return userRepository.save(user);
    }

    private LinkedDestinyAccount saveAccount(
            User user, String destinyMembershipId, int membershipType, boolean crossSavePrimary, String status) {
        LinkedDestinyAccount account = new LinkedDestinyAccount();
        account.setUserId(user.getId());
        account.setDestinyMembershipId(destinyMembershipId);
        account.setMembershipType(membershipType);
        account.setCrossSavePrimary(crossSavePrimary);
        account.setCharactersComponentStatus(status);
        return accountRepository.save(account);
    }

    private Character saveCharacter(LinkedDestinyAccount account, String destinyCharacterId, Instant lastPlayedAt) {
        Character character = new Character();
        character.setLinkedDestinyAccountId(account.getId());
        character.setDestinyCharacterId(destinyCharacterId);
        character.setLastPlayedAt(lastPlayedAt);
        return characterRepository.save(character);
    }

    private static RequestPostProcessor loggedInAs(User user) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
    }
}
