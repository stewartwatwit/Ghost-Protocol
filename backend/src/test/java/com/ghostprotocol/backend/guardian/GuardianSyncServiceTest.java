package com.ghostprotocol.backend.guardian;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import com.ghostprotocol.backend.auth.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Drives GuardianSyncService.sync directly, WireMock standing in for
 * bungie.net so BungieProfileClient runs for real, with
 * LinkedDestinyAccountRepository/CharacterRepository as Mockito mocks — the
 * same seam TokenRefreshJobTest uses for its Bungie call (M3 step 1,
 * tickets 03/04).
 */
@SpringBootTest
class GuardianSyncServiceTest {

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void bungieBaseUrl(DynamicPropertyRegistry registry) {
        registry.add("bungie.base-url", wireMock::baseUrl);
    }

    @Autowired
    private GuardianSyncService guardianSyncService;

    @MockBean
    private LinkedDestinyAccountRepository accountRepository;

    @MockBean
    private CharacterRepository characterRepository;

    private final AtomicLong nextAccountId = new AtomicLong(100);

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        when(accountRepository.findByDestinyMembershipIdAndMembershipType(any(), any())).thenReturn(Optional.empty());
        when(accountRepository.save(any(LinkedDestinyAccount.class))).thenAnswer(invocation -> {
            LinkedDestinyAccount account = invocation.getArgument(0);
            if (account.getId() == null) {
                ReflectionTestUtils.setField(account, "id", nextAccountId.getAndIncrement());
            }
            return account;
        });
        when(accountRepository.findByUserId(any())).thenReturn(List.of());
        when(characterRepository.findByLinkedDestinyAccountIdAndDestinyCharacterId(any(), any()))
                .thenReturn(Optional.empty());
        when(characterRepository.save(any(Character.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void primaryFlaggedCardIsUsedForProfileFetchAndEveryCardIsSaved() {
        stubLinkedProfiles("""
                {
                  "ErrorCode": 1,
                  "Response": { "profiles": [
                    { "membershipId": "AAA", "membershipType": 3, "isCrossSavePrimary": true,
                      "isOverridden": false, "crossSaveOverride": 3, "applicableMembershipTypes": [3, 2] },
                    { "membershipId": "BBB", "membershipType": 2, "isCrossSavePrimary": false,
                      "isOverridden": true, "crossSaveOverride": 3, "applicableMembershipTypes": [] }
                  ] }
                }
                """);
        stubProfile(3, "AAA", """
                { "ErrorCode": 1, "Response": { "characters": { "data": {
                    "C1": { "characterId": "C1", "classType": 1, "light": 1800, "minutesPlayedTotal": "100" }
                } }, "responseMintedTimestamp": "2026-12-01T00:00:00Z" } }
                """);

        guardianSyncService.sync(userWithMembershipId("999"), "the-access-token");

        wireMock.verify(getRequestedFor(urlEqualTo("/Platform/Destiny2/3/Profile/AAA/?components=200")));
        verify(accountRepository, times(2)).save(any(LinkedDestinyAccount.class));

        ArgumentCaptor<Character> characterCaptor = ArgumentCaptor.forClass(Character.class);
        verify(characterRepository).save(characterCaptor.capture());
        assertThat(characterCaptor.getValue().getDestinyCharacterId()).isEqualTo("C1");
        assertThat(characterCaptor.getValue().getLinkedDestinyAccountId()).isEqualTo(100L);
    }

    @Test
    void singleUnflaggedCardFallsBackToPrimary() {
        stubLinkedProfiles("""
                {
                  "ErrorCode": 1,
                  "Response": { "profiles": [
                    { "membershipId": "AAA", "membershipType": 3, "isCrossSavePrimary": false,
                      "isOverridden": false, "crossSaveOverride": null, "applicableMembershipTypes": [3] }
                  ] }
                }
                """);
        stubProfile(3, "AAA", """
                { "ErrorCode": 1, "Response": { "characters": { "data": {} }, "responseMintedTimestamp": "2026-12-01T00:00:00Z" } }
                """);

        guardianSyncService.sync(userWithMembershipId("999"), "the-access-token");

        wireMock.verify(getRequestedFor(urlEqualTo("/Platform/Destiny2/3/Profile/AAA/?components=200")));
        verify(accountRepository).save(any(LinkedDestinyAccount.class));
    }

    @Test
    void unavailableCharactersFetchLeavesExistingCharactersUntouchedAndSetsStatusAbsent() {
        LinkedDestinyAccount existing = new LinkedDestinyAccount();
        ReflectionTestUtils.setField(existing, "id", 55L);
        existing.setUserId(1L);
        existing.setDestinyMembershipId("AAA");
        existing.setMembershipType(3);
        existing.setCharactersComponentStatus("present");
        when(accountRepository.findByDestinyMembershipIdAndMembershipType("AAA", 3))
                .thenReturn(Optional.of(existing));

        stubLinkedProfiles("""
                {
                  "ErrorCode": 1,
                  "Response": { "profiles": [
                    { "membershipId": "AAA", "membershipType": 3, "isCrossSavePrimary": true,
                      "isOverridden": false, "crossSaveOverride": 3, "applicableMembershipTypes": [3] }
                  ] }
                }
                """);
        stubProfile(3, "AAA", """
                { "ErrorCode": 1, "Response": { "characters": { "disabled": true }, "responseMintedTimestamp": "2026-12-01T00:00:00Z" } }
                """);

        guardianSyncService.sync(userWithId(1L, "999"), "the-access-token");

        verify(characterRepository, never()).save(any());
        verify(characterRepository, never()).deleteAllByLinkedDestinyAccountId(any());

        ArgumentCaptor<LinkedDestinyAccount> accountCaptor = ArgumentCaptor.forClass(LinkedDestinyAccount.class);
        verify(accountRepository).save(accountCaptor.capture());
        assertThat(accountCaptor.getValue().getCharactersComponentStatus()).isEqualTo("absent");
    }

    @Test
    void confirmedZeroCharactersFetchSetsStatusPresent() {
        stubLinkedProfiles("""
                {
                  "ErrorCode": 1,
                  "Response": { "profiles": [
                    { "membershipId": "AAA", "membershipType": 3, "isCrossSavePrimary": true,
                      "isOverridden": false, "crossSaveOverride": 3, "applicableMembershipTypes": [3] }
                  ] }
                }
                """);
        stubProfile(3, "AAA", """
                { "ErrorCode": 1, "Response": { "characters": { "data": {} }, "responseMintedTimestamp": "2026-12-01T00:00:00Z" } }
                """);

        guardianSyncService.sync(userWithMembershipId("999"), "the-access-token");

        verify(characterRepository, never()).save(any());

        ArgumentCaptor<LinkedDestinyAccount> accountCaptor = ArgumentCaptor.forClass(LinkedDestinyAccount.class);
        verify(accountRepository).save(accountCaptor.capture());
        assertThat(accountCaptor.getValue().getCharactersComponentStatus()).isEqualTo("present");
    }

    @Test
    void noPrimaryResolvedAmongMultipleCardsSavesAccountsButTouchesNoCharacters() {
        stubLinkedProfiles("""
                {
                  "ErrorCode": 1,
                  "Response": { "profiles": [
                    { "membershipId": "AAA", "membershipType": 3, "isCrossSavePrimary": false,
                      "isOverridden": false, "crossSaveOverride": null, "applicableMembershipTypes": [3] },
                    { "membershipId": "BBB", "membershipType": 2, "isCrossSavePrimary": false,
                      "isOverridden": false, "crossSaveOverride": null, "applicableMembershipTypes": [2] }
                  ] }
                }
                """);

        guardianSyncService.sync(userWithMembershipId("999"), "the-access-token");

        wireMock.verify(0, getRequestedFor(urlMatching("/Platform/Destiny2/\\d+/Profile/.*/\\?components=200")));
        verify(accountRepository, times(2)).save(any(LinkedDestinyAccount.class));
        verify(characterRepository, never()).save(any());
        verify(characterRepository, never()).deleteAllByLinkedDestinyAccountId(any());
    }

    @Test
    void zeroLinkedProfilesIsASilentNoOp() {
        stubLinkedProfiles("""
                { "ErrorCode": 1, "Response": { "profiles": [] } }
                """);

        guardianSyncService.sync(userWithMembershipId("999"), "the-access-token");

        verify(accountRepository, never()).save(any());
        verify(characterRepository, never()).save(any());
    }

    @Test
    void cardOwnedByAnotherUserHardFailsAndWritesNothing() {
        LinkedDestinyAccount existingForAnotherUser = new LinkedDestinyAccount();
        ReflectionTestUtils.setField(existingForAnotherUser, "id", 42L);
        existingForAnotherUser.setUserId(777L);
        when(accountRepository.findByDestinyMembershipIdAndMembershipType("AAA", 3))
                .thenReturn(Optional.of(existingForAnotherUser));

        stubLinkedProfiles("""
                {
                  "ErrorCode": 1,
                  "Response": { "profiles": [
                    { "membershipId": "AAA", "membershipType": 3, "isCrossSavePrimary": true,
                      "isOverridden": false, "crossSaveOverride": 3, "applicableMembershipTypes": [3] }
                  ] }
                }
                """);
        stubProfile(3, "AAA", """
                { "ErrorCode": 1, "Response": { "characters": { "data": {} }, "responseMintedTimestamp": "2026-12-01T00:00:00Z" } }
                """);

        assertThatThrownBy(() -> guardianSyncService.sync(userWithMembershipId("999"), "the-access-token"))
                .isInstanceOf(GuardianAccountConflictException.class);

        verify(accountRepository, never()).save(any());
        verify(characterRepository, never()).save(any());
    }

    @Test
    void accountLosingPrimaryStatusHasItsStaleCharactersDeleted() {
        LinkedDestinyAccount formerPrimary = new LinkedDestinyAccount();
        ReflectionTestUtils.setField(formerPrimary, "id", 10L);
        formerPrimary.setUserId(1L);
        formerPrimary.setDestinyMembershipId("OLD");
        formerPrimary.setMembershipType(1);
        formerPrimary.setCharactersComponentStatus("present");

        LinkedDestinyAccount newPrimary = new LinkedDestinyAccount();
        ReflectionTestUtils.setField(newPrimary, "id", 20L);
        newPrimary.setUserId(1L);
        newPrimary.setDestinyMembershipId("AAA");
        newPrimary.setMembershipType(3);

        when(accountRepository.findByDestinyMembershipIdAndMembershipType("OLD", 1))
                .thenReturn(Optional.of(formerPrimary));
        when(accountRepository.findByDestinyMembershipIdAndMembershipType("AAA", 3))
                .thenReturn(Optional.of(newPrimary));
        when(accountRepository.findByUserId(1L)).thenReturn(List.of(formerPrimary, newPrimary));

        stubLinkedProfiles("""
                {
                  "ErrorCode": 1,
                  "Response": { "profiles": [
                    { "membershipId": "OLD", "membershipType": 1, "isCrossSavePrimary": false,
                      "isOverridden": false, "crossSaveOverride": null, "applicableMembershipTypes": [] },
                    { "membershipId": "AAA", "membershipType": 3, "isCrossSavePrimary": true,
                      "isOverridden": false, "crossSaveOverride": 3, "applicableMembershipTypes": [3] }
                  ] }
                }
                """);
        stubProfile(3, "AAA", """
                { "ErrorCode": 1, "Response": { "characters": { "data": {} }, "responseMintedTimestamp": "2026-12-01T00:00:00Z" } }
                """);

        guardianSyncService.sync(userWithId(1L, "999"), "the-access-token");

        verify(characterRepository).deleteAllByLinkedDestinyAccountId(10L);
        verify(characterRepository, never()).deleteAllByLinkedDestinyAccountId(20L);
        // Once from the initial card upsert, once more from cleanUpNonPrimaryAccounts' status reset.
        verify(accountRepository, times(2)).save(formerPrimary);
        assertThat(formerPrimary.getCharactersComponentStatus()).isEqualTo("unknown");
    }

    @Test
    void nonPrimaryAccountAlreadyUnknownIsNotResavedDuringCleanup() {
        LinkedDestinyAccount formerPrimary = new LinkedDestinyAccount();
        ReflectionTestUtils.setField(formerPrimary, "id", 10L);
        formerPrimary.setUserId(1L);
        formerPrimary.setDestinyMembershipId("OLD");
        formerPrimary.setMembershipType(1);
        // charactersComponentStatus defaults to "unknown" already.

        LinkedDestinyAccount newPrimary = new LinkedDestinyAccount();
        ReflectionTestUtils.setField(newPrimary, "id", 20L);
        newPrimary.setUserId(1L);
        newPrimary.setDestinyMembershipId("AAA");
        newPrimary.setMembershipType(3);

        when(accountRepository.findByDestinyMembershipIdAndMembershipType("OLD", 1))
                .thenReturn(Optional.of(formerPrimary));
        when(accountRepository.findByDestinyMembershipIdAndMembershipType("AAA", 3))
                .thenReturn(Optional.of(newPrimary));
        when(accountRepository.findByUserId(1L)).thenReturn(List.of(formerPrimary, newPrimary));

        stubLinkedProfiles("""
                {
                  "ErrorCode": 1,
                  "Response": { "profiles": [
                    { "membershipId": "OLD", "membershipType": 1, "isCrossSavePrimary": false,
                      "isOverridden": false, "crossSaveOverride": null, "applicableMembershipTypes": [] },
                    { "membershipId": "AAA", "membershipType": 3, "isCrossSavePrimary": true,
                      "isOverridden": false, "crossSaveOverride": 3, "applicableMembershipTypes": [3] }
                  ] }
                }
                """);
        stubProfile(3, "AAA", """
                { "ErrorCode": 1, "Response": { "characters": { "data": {} }, "responseMintedTimestamp": "2026-12-01T00:00:00Z" } }
                """);

        guardianSyncService.sync(userWithId(1L, "999"), "the-access-token");

        verify(characterRepository).deleteAllByLinkedDestinyAccountId(10L);
        // Only the regular card-upsert save — already "unknown", so cleanup skips its no-op save.
        verify(accountRepository, times(1)).save(formerPrimary);
        assertThat(formerPrimary.getCharactersComponentStatus()).isEqualTo("unknown");
    }

    @Test
    void resyncingAnAlreadyLinkedAccountUpdatesRatherThanDuplicates() {
        LinkedDestinyAccount existing = new LinkedDestinyAccount();
        ReflectionTestUtils.setField(existing, "id", 55L);
        existing.setUserId(1L);
        existing.setDestinyMembershipId("AAA");
        existing.setMembershipType(3);
        existing.setCrossSavePrimary(false);
        when(accountRepository.findByDestinyMembershipIdAndMembershipType("AAA", 3))
                .thenReturn(Optional.of(existing));

        Character existingCharacter = new Character();
        ReflectionTestUtils.setField(existingCharacter, "id", 70L);
        existingCharacter.setLinkedDestinyAccountId(55L);
        existingCharacter.setDestinyCharacterId("C1");
        when(characterRepository.findByLinkedDestinyAccountIdAndDestinyCharacterId(55L, "C1"))
                .thenReturn(Optional.of(existingCharacter));

        stubLinkedProfiles("""
                {
                  "ErrorCode": 1,
                  "Response": { "profiles": [
                    { "membershipId": "AAA", "membershipType": 3, "isCrossSavePrimary": true,
                      "isOverridden": false, "crossSaveOverride": 3, "applicableMembershipTypes": [3] }
                  ] }
                }
                """);
        stubProfile(3, "AAA", """
                { "ErrorCode": 1, "Response": { "characters": { "data": {
                    "C1": { "characterId": "C1", "classType": 2, "light": 1900, "minutesPlayedTotal": "200" }
                } }, "responseMintedTimestamp": "2026-12-01T00:00:00Z" } }
                """);

        guardianSyncService.sync(userWithId(1L, "999"), "the-access-token");

        ArgumentCaptor<LinkedDestinyAccount> accountCaptor = ArgumentCaptor.forClass(LinkedDestinyAccount.class);
        verify(accountRepository).save(accountCaptor.capture());
        assertThat(accountCaptor.getValue().getId()).isEqualTo(55L);
        assertThat(accountCaptor.getValue().isCrossSavePrimary()).isTrue();
        assertThat(accountCaptor.getValue().getCharactersComponentStatus()).isEqualTo("present");

        ArgumentCaptor<Character> characterCaptor = ArgumentCaptor.forClass(Character.class);
        verify(characterRepository).save(characterCaptor.capture());
        assertThat(characterCaptor.getValue().getId()).isEqualTo(70L);
        assertThat(characterCaptor.getValue().getLightLevel()).isEqualTo(1900);
    }

    private static User userWithMembershipId(String bungieMembershipId) {
        return userWithId(1L, bungieMembershipId);
    }

    private static User userWithId(Long id, String bungieMembershipId) {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", id);
        user.setBungieMembershipId(bungieMembershipId);
        return user;
    }

    private void stubLinkedProfiles(String body) {
        wireMock.stubFor(get(urlMatching("/Platform/Destiny2/254/Profile/.*/LinkedProfiles/\\?getAllMemberships=true"))
                .willReturn(okJson(body)));
    }

    private void stubProfile(int membershipType, String destinyMembershipId, String body) {
        wireMock.stubFor(get(urlEqualTo(
                "/Platform/Destiny2/" + membershipType + "/Profile/" + destinyMembershipId + "/?components=200"))
                .willReturn(okJson(body)));
    }
}
