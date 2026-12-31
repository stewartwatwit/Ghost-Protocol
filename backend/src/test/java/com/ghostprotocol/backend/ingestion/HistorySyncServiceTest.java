package com.ghostprotocol.backend.ingestion;

import com.ghostprotocol.backend.activity.Activity;
import com.ghostprotocol.backend.activity.ActivityParticipant;
import com.ghostprotocol.backend.activity.ActivityParticipantRepository;
import com.ghostprotocol.backend.activity.ActivityRepository;
import com.ghostprotocol.backend.activity.ActivitySaveService;
import com.ghostprotocol.backend.auth.BungieOAuthToken;
import com.ghostprotocol.backend.auth.BungieOAuthTokenRepository;
import com.ghostprotocol.backend.auth.TokenEncryptionService;
import com.ghostprotocol.backend.auth.User;
import com.ghostprotocol.backend.auth.UserRepository;
import com.ghostprotocol.backend.auth.UserStatus;
import com.ghostprotocol.backend.bungie.ActivityDetails;
import com.ghostprotocol.backend.bungie.PostGameReport;
import com.ghostprotocol.backend.bungie.ReportParticipant;
import com.ghostprotocol.backend.guardian.Character;
import com.ghostprotocol.backend.guardian.CharacterRepository;
import com.ghostprotocol.backend.guardian.LinkedDestinyAccount;
import com.ghostprotocol.backend.guardian.LinkedDestinyAccountRepository;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

/**
 * Runs a real history sync (WireMock standing in for bungie.net, real
 * repositories on H2) and asserts what ends up in the tables and which pages
 * were requested. An activity's period follows its instance ID, so a higher ID
 * is a newer activity.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class HistorySyncServiceTest {

    private static final int STEAM = 3;

    /** Run just before WireMock sends each reply, to change things between two pages. */
    private static Runnable beforeReply = () -> {
    };

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().extensions(new ServeEventListener() {
                @Override
                public void beforeResponseSent(ServeEvent serveEvent, Parameters parameters) {
                    beforeReply.run();
                }

                @Override
                public String getName() {
                    return "before-reply";
                }
            }))
            .build();

    @DynamicPropertySource
    static void bungieBaseUrl(DynamicPropertyRegistry registry) {
        registry.add("bungie.base-url", wireMock::baseUrl);
    }

    @Autowired
    private HistorySyncService historySync;

    @SpyBean
    private SyncCheckpointRepository checkpoints;

    @SpyBean
    private ActivitySaveService activitySaveService;

    @Autowired
    private ActivityRepository activities;

    @Autowired
    private ActivityParticipantRepository participants;

    @Autowired
    private CharacterRepository characters;

    @Autowired
    private LinkedDestinyAccountRepository accounts;

    @Autowired
    private UserRepository users;

    @Autowired
    private BungieOAuthTokenRepository tokens;

    @Autowired
    private TokenEncryptionService encryption;

    private Long userId;
    private Long accountId;

    @BeforeEach
    void setUp() {
        beforeReply = () -> {
        };
        checkpoints.deleteAll();
        participants.deleteAll();
        activities.deleteAll();
        characters.deleteAll();
        accounts.deleteAll();
        tokens.deleteAll();
        users.deleteAll();

        User user = new User();
        user.setBungieMembershipId("20000001");
        user.setStatus(UserStatus.active);
        userId = users.save(user).getId();

        LinkedDestinyAccount account = new LinkedDestinyAccount();
        account.setUserId(userId);
        account.setDestinyMembershipId("steam-a");
        account.setMembershipType(STEAM);
        account.setCrossSavePrimary(true);
        accountId = accounts.save(account).getId();

        saveToken("token-1");
    }

    @Test
    void aMultiPageBackfillSavesEveryActivityAndIsMarkedFinished() {
        Character hunter = saveCharacter("hunter");
        stubPage("hunter", 0, 6, 5);
        stubPage("hunter", 1, 4, 3);
        stubPage("hunter", 2, 2, 1);
        stubEnd("hunter", 3);

        historySync.sync(userId);

        assertThat(savedInstanceIds()).containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(participants.findAll()).hasSize(6)
                .allSatisfy(row -> assertThat(row.getCharacterId()).isEqualTo(hunter.getId()));
        SyncCheckpoint checkpoint = checkpoint(hunter);
        assertThat(checkpoint.getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(checkpoint.isBackfillComplete()).isTrue();
        assertThat(checkpoint.getFurthestPageScanned()).isEqualTo(2);
        assertThat(checkpoint.getNewestPeriodSeen()).isEqualTo(periodOf(6));
        assertThat(checkpoint.getLastSyncedAt()).isNotNull();
        assertThat(requestedPages("hunter")).containsExactly(0, 1, 2, 3);
    }

    @Test
    void aBackfillThatFailsPartwayResumesAtItsLastPageWithNoGapsOrDuplicates() {
        Character hunter = saveCharacter("hunter");
        stubPage("hunter", 0, 6, 5);
        stubPage("hunter", 1, 4, 3);
        stubFailure("hunter", 2);

        historySync.sync(userId);

        SyncCheckpoint failed = checkpoint(hunter);
        assertThat(failed.getStatus()).isEqualTo(SyncStatus.error);
        assertThat(failed.getLastError()).contains("HTTP status 500");
        assertThat(failed.getFurthestPageScanned()).isEqualTo(1);
        assertThat(failed.getNewestPeriodSeen()).isEqualTo(periodOf(6));
        assertThat(failed.isBackfillComplete()).isFalse();
        assertThat(failed.getLastSyncedAt()).isNull();

        // A new activity has pushed everything along by one.
        wireMock.resetAll();
        stubPage("hunter", 0, 7, 6);
        stubPage("hunter", 1, 5, 4);
        stubPage("hunter", 2, 3, 2);
        stubPage("hunter", 3, 1);
        stubEnd("hunter", 4);

        historySync.sync(userId);

        assertThat(requestedPages("hunter")).containsExactly(1, 2, 3, 4);
        // 7 is left for the first catch-up.
        assertThat(savedInstanceIds()).containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(participants.findAll()).hasSize(6);
        SyncCheckpoint finished = checkpoint(hunter);
        assertThat(finished.getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(finished.isBackfillComplete()).isTrue();
        assertThat(finished.getFurthestPageScanned()).isEqualTo(3);
        assertThat(finished.getNewestPeriodSeen()).isEqualTo(periodOf(6));

        // The first catch-up.
        wireMock.resetRequests();
        historySync.sync(userId);

        assertThat(requestedPages("hunter")).containsExactly(0);
        assertThat(savedInstanceIds()).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L);
        assertThat(participants.findAll()).hasSize(7);
        assertThat(checkpoint(hunter).getNewestPeriodSeen()).isEqualTo(periodOf(7));
    }

    @Test
    void aCatchUpSavesNewActivitiesAndRequestsOnlyThePagesItNeeds() {
        Character hunter = saveCharacter("hunter");
        stubPage("hunter", 0, 4, 3);
        stubPage("hunter", 1, 2, 1);
        stubEnd("hunter", 2);
        historySync.sync(userId);
        Instant backfilledAt = checkpoint(hunter).getLastSyncedAt();

        wireMock.resetAll();
        stubPage("hunter", 0, 7, 6);
        stubPage("hunter", 1, 5, 4);
        historySync.sync(userId);

        assertThat(requestedPages("hunter")).containsExactly(0, 1);
        assertThat(savedInstanceIds()).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L);
        assertThat(participants.findAll()).hasSize(7);
        SyncCheckpoint caughtUp = checkpoint(hunter);
        assertThat(caughtUp.getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(caughtUp.getNewestPeriodSeen()).isEqualTo(periodOf(7));
        assertThat(caughtUp.getFurthestPageScanned()).isEqualTo(1);
        assertThat(caughtUp.getLastSyncedAt()).isAfter(backfilledAt);
    }

    @Test
    void aCatchUpWithNothingNewSavesNothingAndNeverMovesTheDateBack() {
        Character hunter = saveCharacter("hunter");
        stubPage("hunter", 0, 2, 1);
        stubEnd("hunter", 1);
        historySync.sync(userId);

        wireMock.resetRequests();
        historySync.sync(userId);

        assertThat(requestedPages("hunter")).containsExactly(0);
        assertThat(savedInstanceIds()).containsExactly(1L, 2L);
        assertThat(participants.findAll()).hasSize(2);
        assertThat(checkpoint(hunter).getNewestPeriodSeen()).isEqualTo(periodOf(2));

        // Bungie's newest is now older than the date, then there is nothing at all.
        stubPage("hunter", 0, 1);
        historySync.sync(userId);
        assertThat(checkpoint(hunter).getNewestPeriodSeen()).isEqualTo(periodOf(2));
        stubEnd("hunter", 0);
        historySync.sync(userId);
        assertThat(checkpoint(hunter).getNewestPeriodSeen()).isEqualTo(periodOf(2));
        assertThat(checkpoint(hunter).getStatus()).isEqualTo(SyncStatus.idle);
    }

    @Test
    void aCatchUpThatFailsAfterItsFirstPageKeepsTheDateAndTheNextRunFillsTheGap() {
        Character hunter = saveCharacter("hunter");
        stubPage("hunter", 0, 2, 1);
        stubEnd("hunter", 1);
        historySync.sync(userId);

        wireMock.resetAll();
        stubPage("hunter", 0, 6, 5);
        stubFailure("hunter", 1);
        historySync.sync(userId);

        SyncCheckpoint failed = checkpoint(hunter);
        assertThat(failed.getStatus()).isEqualTo(SyncStatus.error);
        assertThat(failed.getConsecutiveErrorCount()).isEqualTo(1);
        assertThat(failed.getNewestPeriodSeen()).isEqualTo(periodOf(2));
        assertThat(failed.getFurthestPageScanned()).isZero();
        assertThat(failed.isBackfillComplete()).isTrue();

        wireMock.resetAll();
        stubPage("hunter", 0, 6, 5);
        stubPage("hunter", 1, 4, 3);
        stubPage("hunter", 2, 2, 1);
        historySync.sync(userId);

        assertThat(requestedPages("hunter")).containsExactly(0, 1, 2);
        assertThat(savedInstanceIds()).containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(checkpoint(hunter).getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(checkpoint(hunter).getNewestPeriodSeen()).isEqualTo(periodOf(6));
    }

    @Test
    void aCatchUpAfterAnEmptyBackfillReadsToTheEnd() {
        Character hunter = saveCharacter("hunter");
        stubEnd("hunter", 0);
        historySync.sync(userId);

        wireMock.resetAll();
        stubPage("hunter", 0, 2);
        stubPage("hunter", 1, 1);
        stubEnd("hunter", 2);
        historySync.sync(userId);

        assertThat(requestedPages("hunter")).containsExactly(0, 1, 2);
        assertThat(savedInstanceIds()).containsExactly(1L, 2L);
        assertThat(checkpoint(hunter).getNewestPeriodSeen()).isEqualTo(periodOf(2));
    }

    @Test
    void activitiesSavedByAnotherUsersSyncDoNotStopABackfillEarly() {
        Character hunter = saveCharacter("hunter");
        saveByAnotherUsersReport("hunter", 4, 3);
        stubPage("hunter", 0, 4, 3);
        stubPage("hunter", 1, 2, 1);
        stubEnd("hunter", 2);

        historySync.sync(userId);

        assertThat(requestedPages("hunter")).containsExactly(0, 1, 2);
        assertThat(savedInstanceIds()).containsExactly(1L, 2L, 3L, 4L);
        assertThat(participants.findAll()).hasSize(4)
                .allSatisfy(row -> assertThat(row.getCharacterId()).isEqualTo(hunter.getId()));
    }

    @Test
    void activitiesSavedByAnotherUsersSyncDoNotStopACatchUpEarly() {
        Character hunter = saveCharacter("hunter");
        stubPage("hunter", 0, 2, 1);
        stubEnd("hunter", 1);
        historySync.sync(userId);
        saveByAnotherUsersReport("hunter", 6, 5);

        wireMock.resetAll();
        stubPage("hunter", 0, 6, 5);
        stubPage("hunter", 1, 4, 3);
        stubPage("hunter", 2, 2, 1);
        historySync.sync(userId);

        assertThat(requestedPages("hunter")).containsExactly(0, 1, 2);
        assertThat(savedInstanceIds()).containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(participants.findAll()).hasSize(6);
    }

    @Test
    void oneCharactersFailureIsCountedWhileTheOthersSyncAndALaterSuccessClearsIt() {
        Character hunter = saveCharacter("hunter");
        Character titan = saveCharacter("titan");
        stubFailure("hunter", 0);
        stubPage("titan", 0, 1);
        stubEnd("titan", 1);

        historySync.sync(userId);
        historySync.sync(userId);

        assertThat(checkpoint(hunter).getStatus()).isEqualTo(SyncStatus.error);
        assertThat(checkpoint(hunter).getConsecutiveErrorCount()).isEqualTo(2);
        assertThat(checkpoint(titan).getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(checkpoint(titan).isBackfillComplete()).isTrue();
        assertThat(savedInstanceIds()).containsExactly(1L);

        stubPage("hunter", 0, 2);
        stubEnd("hunter", 1);
        historySync.sync(userId);

        SyncCheckpoint recovered = checkpoint(hunter);
        assertThat(recovered.getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(recovered.getLastError()).isNull();
        assertThat(recovered.getConsecutiveErrorCount()).isZero();
        assertThat(savedInstanceIds()).containsExactly(1L, 2L);
    }

    @Test
    void aCheckpointThatCannotBeSavedDoesNotStopTheOtherCharacters(CapturedOutput output) {
        Character hunter = saveCharacter("hunter");
        Character titan = saveCharacter("titan");
        stubEnd("hunter", 0);
        stubEnd("titan", 0);
        doThrow(new DataAccessResourceFailureException("connection dropped")).when(checkpoints)
                .save(argThat(checkpoint -> checkpoint.getCharacterId().equals(hunter.getId())
                        && checkpoint.getStatus() == SyncStatus.idle));

        historySync.sync(userId);

        assertThat(checkpoint(titan).isBackfillComplete()).isTrue();
        assertThat(checkpoint(hunter).isBackfillComplete()).isFalse();
        assertThat(output).contains("connection dropped");
    }

    @Test
    void aPageWithNoUsableActivitiesDoesNotEndTheRun() {
        Character hunter = saveCharacter("hunter");
        stubJson("hunter", 0, "{ \"Response\": { \"activities\": [ { } ] }, \"ErrorCode\": 1 }");
        stubPage("hunter", 1, 2, 1);
        stubEnd("hunter", 2);

        historySync.sync(userId);

        assertThat(savedInstanceIds()).containsExactly(1L, 2L);
        assertThat(checkpoint(hunter).getNewestPeriodSeen()).isEqualTo(periodOf(2));
        assertThat(checkpoint(hunter).isBackfillComplete()).isTrue();
    }

    @Test
    void aCharacterWithNoHistoryFinishesItsBackfill() {
        Character hunter = saveCharacter("hunter");
        stubEnd("hunter", 0);

        historySync.sync(userId);

        SyncCheckpoint checkpoint = checkpoint(hunter);
        assertThat(checkpoint.getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(checkpoint.isBackfillComplete()).isTrue();
        assertThat(checkpoint.getNewestPeriodSeen()).isNull();
        assertThat(activities.findAll()).isEmpty();
    }

    @Test
    void aRowLeftInProgressIsResumed() {
        Character hunter = saveCharacter("hunter");
        SyncCheckpoint interrupted = new SyncCheckpoint(hunter.getId());
        interrupted.setStatus(SyncStatus.in_progress);
        interrupted.setFurthestPageScanned(1);
        checkpoints.save(interrupted);
        stubPage("hunter", 1, 1);
        stubEnd("hunter", 2);

        historySync.sync(userId);

        assertThat(requestedPages("hunter")).containsExactly(1, 2);
        assertThat(checkpoint(hunter).getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(checkpoint(hunter).isBackfillComplete()).isTrue();
    }

    @Test
    void aTokenChangedPartwayIsUsedForTheNextPageAndNoTokenIsSavedOrLogged(CapturedOutput output) {
        Character hunter = saveCharacter("hunter");
        stubPage("hunter", 0, 2, 1);
        // Bungie's reply echoes the token, so the saved reason must not carry the reply.
        wireMock.stubFor(get(urlPathEqualTo(path("hunter"))).withQueryParam("page", equalTo("1"))
                .willReturn(aResponse().withStatus(401).withBody("bad token secret-token-2")));
        saveToken("secret-token-1");
        beforeReply = () -> {
            beforeReply = () -> {
            };
            saveToken("secret-token-2");
        };

        historySync.sync(userId);

        assertThat(wireMock.getAllServeEvents())
                .extracting(event -> event.getRequest().getHeader("Authorization"))
                .containsExactlyInAnyOrder("Bearer secret-token-1", "Bearer secret-token-2");
        assertThat(checkpoint(hunter).getLastError()).contains("HTTP status 401").doesNotContain("secret-token");
        assertThat(output).contains("History sync failed").doesNotContain("secret-token");
    }

    @Test
    void anActivityThatCannotBeSavedIsSkippedWithAWarningAndTheRestIsSaved(CapturedOutput output) {
        Character hunter = saveCharacter("hunter");
        // A kill count too big for its column, and an instance ID that isn't a number.
        stubJson("hunter", 0, "{ \"Response\": { \"activities\": ["
                + String.join(",", item("4", 4, "1.0"), item("3", 3, "1e10"), item("bad-id", 2, "1.0"),
                        item("1", 1, "1.0"))
                + "] }, \"ErrorCode\": 1 }");
        stubEnd("hunter", 1);

        historySync.sync(userId);

        assertThat(savedInstanceIds()).containsExactly(1L, 4L);
        assertThat(participants.findAll()).hasSize(2);
        assertThat(checkpoint(hunter).getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(checkpoint(hunter).isBackfillComplete()).isTrue();
        assertThat(output)
                .contains("Skipping activity instanceId=3, its data can't be saved: java.lang.ArithmeticException")
                .contains("Skipping activity instanceId=bad-id, its data can't be saved: "
                        + "java.lang.NumberFormatException");
    }

    @Test
    void aFailureThatIsNotTheActivitysDataEndsTheRunWithoutRecordingThePage(CapturedOutput output) {
        Character hunter = saveCharacter("hunter");
        stubPage("hunter", 0, 4, 3);
        stubPage("hunter", 1, 2, 1);
        stubEnd("hunter", 2);
        doThrow(new DataAccessResourceFailureException("database is gone")).when(activitySaveService)
                .saveHistoryActivity(any(), argThat(history -> history.activity().instanceId().equals("2")));

        historySync.sync(userId);

        SyncCheckpoint failed = checkpoint(hunter);
        assertThat(failed.getStatus()).isEqualTo(SyncStatus.error);
        assertThat(failed.getLastError()).contains("database is gone");
        assertThat(failed.getFurthestPageScanned()).isZero();
        assertThat(failed.isBackfillComplete()).isFalse();
        assertThat(savedInstanceIds()).containsExactly(3L, 4L);
        assertThat(requestedPages("hunter")).containsExactly(0, 1);
        assertThat(output).doesNotContain("Skipping activity");
    }

    @Test
    void aCharacterDeletedPartwayEndsItsRunAndTheOthersStillSync(CapturedOutput output) {
        Character hunter = saveCharacter("hunter");
        Character titan = saveCharacter("titan");
        stubPage("hunter", 0, 4, 3);
        stubPage("hunter", 1, 2, 1);
        stubEnd("hunter", 2);
        stubPage("titan", 0, 5);
        stubEnd("titan", 1);
        // Before the second reply, which is the hunter's page 1.
        beforeReply = () -> beforeReply = () -> {
            beforeReply = () -> {
            };
            delete(hunter);
        };

        historySync.sync(userId);

        assertThat(checkpoints.findByCharacterId(hunter.getId())).isEmpty();
        assertThat(requestedPages("hunter")).containsExactly(0, 1);
        assertThat(savedInstanceIds()).containsExactly(3L, 4L, 5L);
        assertThat(checkpoint(titan).getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(output).contains("the character was deleted")
                .doesNotContain("History sync failed", "Skipping activity");
    }

    @Test
    void aCharacterDeletedBeforeItsTurnGetsNoCheckpointAndTheOthersStillSync() {
        saveCharacter("hunter");
        Character titan = saveCharacter("titan");
        Character warlock = saveCharacter("warlock");
        stubEnd("hunter", 0);
        stubEnd("warlock", 0);
        beforeReply = () -> {
            beforeReply = () -> {
            };
            delete(titan);
        };

        historySync.sync(userId);

        assertThat(checkpoints.findByCharacterId(titan.getId())).isEmpty();
        assertThat(requestedPages("titan")).isEmpty();
        assertThat(checkpoint(warlock).getStatus()).isEqualTo(SyncStatus.idle);
    }

    /** H2 has no foreign key here, so the failure Postgres would give is thrown by hand. */
    @Test
    void aSaveRefusedBecauseTheCharacterWasDeletedIsNotTreatedAsABadActivity(CapturedOutput output) {
        Character hunter = saveCharacter("hunter");
        Character titan = saveCharacter("titan");
        stubPage("hunter", 0, 2, 1);
        stubEnd("titan", 0);
        doAnswer(invocation -> {
            // On another thread, so the save's rollback does not undo it.
            CompletableFuture.runAsync(() -> delete(hunter)).join();
            throw new DataIntegrityViolationException("foreign key violation");
        }).when(activitySaveService).saveHistoryActivity(any(), any());

        historySync.sync(userId);

        assertThat(checkpoints.findByCharacterId(hunter.getId())).isEmpty();
        assertThat(requestedPages("hunter")).containsExactly(0);
        assertThat(checkpoint(titan).getStatus()).isEqualTo(SyncStatus.idle);
        assertThat(output).doesNotContain("Skipping activity");
    }

    /** With its checkpoint, as the Postgres cascade does. */
    private void delete(Character character) {
        checkpoints.findByCharacterId(character.getId()).ifPresent(checkpoints::delete);
        characters.deleteById(character.getId());
    }

    private void saveToken(String accessToken) {
        BungieOAuthToken token = tokens.findByUserId(userId).orElseGet(BungieOAuthToken::new);
        token.setUserId(userId);
        token.setAccessTokenEncrypted(encryption.encrypt(accessToken));
        token.setRefreshTokenEncrypted(encryption.encrypt("refresh"));
        token.setAccessTokenExpiresAt(Instant.now().plusSeconds(3600));
        tokens.save(token);
    }

    private Character saveCharacter(String destinyCharacterId) {
        Character character = new Character();
        character.setLinkedDestinyAccountId(accountId);
        character.setDestinyCharacterId(destinyCharacterId);
        return characters.save(character);
    }

    /** As another user's sync leaves them: a report with a participant row for this character. */
    private void saveByAnotherUsersReport(String destinyCharacterId, long... instanceIds) {
        for (long id : instanceIds) {
            activitySaveService.saveReport(new PostGameReport(
                    new ActivityDetails(String.valueOf(id), periodOf(id), 11L, null, 5, null, false), null,
                    List.of(new ReportParticipant(destinyCharacterId, "steam-a", STEAM, "Player", null,
                            Map.of(), Map.of(), null))));
        }
    }

    private SyncCheckpoint checkpoint(Character character) {
        return checkpoints.findByCharacterId(character.getId()).orElseThrow();
    }

    private List<Long> savedInstanceIds() {
        return activities.findAll().stream().map(Activity::getBungieInstanceId).sorted().toList();
    }

    private static Instant periodOf(long instanceId) {
        return Instant.parse("2026-01-01T00:00:00Z").plusSeconds(instanceId * 3600);
    }

    private static String path(String characterId) {
        return "/Platform/Destiny2/3/Account/steam-a/Character/" + characterId + "/Stats/Activities/";
    }

    private static void stubPage(String characterId, int page, long... instanceIds) {
        String items = Arrays.stream(instanceIds)
                .mapToObj(id -> item(String.valueOf(id), id, "1.0"))
                .collect(Collectors.joining(","));
        stubJson(characterId, page, "{ \"Response\": { \"activities\": [" + items + "] }, \"ErrorCode\": 1 }");
    }

    private static String item(String instanceId, long periodId, String kills) {
        return """
                { "period": "%s",
                  "activityDetails": { "instanceId": "%s", "mode": 5, "directorActivityHash": 11 },
                  "values": { "kills": { "basic": { "value": %s } } } }"""
                .formatted(periodOf(periodId), instanceId, kills);
    }

    private static void stubEnd(String characterId, int page) {
        stubJson(characterId, page, "{ \"Response\": {}, \"ErrorCode\": 1 }");
    }

    private static void stubJson(String characterId, int page, String body) {
        wireMock.stubFor(get(urlPathEqualTo(path(characterId))).withQueryParam("page", equalTo(String.valueOf(page)))
                .willReturn(okJson(body)));
    }

    private static void stubFailure(String characterId, int page) {
        wireMock.stubFor(get(urlPathEqualTo(path(characterId))).withQueryParam("page", equalTo(String.valueOf(page)))
                .willReturn(aResponse().withStatus(500)));
    }

    /** In the order asked for. */
    private static List<Integer> requestedPages(String characterId) {
        return wireMock.getAllServeEvents().reversed().stream()
                .filter(event -> event.getRequest().getUrl().startsWith(path(characterId)))
                .map(event -> Integer.valueOf(event.getRequest().queryParameter("page").firstValue()))
                .toList();
    }
}
