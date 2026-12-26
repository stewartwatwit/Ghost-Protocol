package com.ghostprotocol.backend.activity;

import com.ghostprotocol.backend.bungie.ActivityDetails;
import com.ghostprotocol.backend.bungie.ActivityHistoryPage;
import com.ghostprotocol.backend.bungie.PostGameReport;
import com.ghostprotocol.backend.bungie.ReportParticipant;
import com.ghostprotocol.backend.bungie.ReportWeapon;
import com.ghostprotocol.backend.guardian.Character;
import com.ghostprotocol.backend.guardian.CharacterRepository;
import com.ghostprotocol.backend.bungie.BungieManifestClient;
import com.ghostprotocol.backend.bungie.DestinyManifest;
import com.ghostprotocol.backend.bungie.HistoryActivity;
import com.ghostprotocol.backend.bungie.ManifestWeapon;
import com.ghostprotocol.backend.weapon.ManifestVersionRepository;
import com.ghostprotocol.backend.weapon.ManifestSyncService;
import com.ghostprotocol.backend.weapon.WeaponDefinition;
import com.ghostprotocol.backend.weapon.WeaponDefinitionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

/**
 * Saving activities end to end: real repositories on H2, the bungie module's
 * records in, and what is asserted is what ends up in the tables.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class ActivitySaveServiceTest {

    @Autowired
    private ActivitySaveService saveService;

    @Autowired
    private ActivityRepository activities;

    @Autowired
    private ActivityParticipantRepository participants;

    @Autowired
    private CharacterRepository characters;

    @Autowired
    private ActivityWeaponUsageRepository usages;

    @Autowired
    private ManifestSyncService manifestSync;

    @Autowired
    private ManifestVersionRepository versions;

    @MockBean
    private BungieManifestClient manifestClient;

    @Autowired
    private WeaponDefinitionRepository weapons;

    @BeforeEach
    void emptyTheTables() {
        usages.deleteAll();
        weapons.deleteAll();
        versions.deleteAll();
        participants.deleteAll();
        activities.deleteAll();
        characters.deleteAll();
    }

    @Test
    void aUserGetsAFullRowAndANonUserASlimOne() {
        Character mine = saveCharacter("100");

        saveService.saveReport(report(player("100", "Me", 7), player("200", "Them", 3)));

        assertThat(activities.findAll())
                .extracting(Activity::getBungieInstanceId, Activity::getPgcrStatus, Activity::getActivityHash,
                        Activity::getReferenceId, Activity::getMode, Activity::getWasStartedFromBeginning)
                .containsExactly(tuple(555L, "complete", 11L, 22L, 5, true));
        ActivityParticipant full = row("100");
        assertThat(full.getCharacterId()).isEqualTo(mine.getId());
        assertThat(full.getBungieDestinyUserInfo()).isEqualTo(new DestinyUserInfo("m100", 3, "Me"));
        assertThat(full.getStanding()).isEqualTo(1);
        assertThat(full.getCompleted()).isTrue();
        assertThat(List.of(full.getKills(), full.getDeaths(), full.getAssists(), full.getScore()))
                .containsExactly(7, 2, 3, 40);
        assertThat(full.getValues()).containsKey("efficiency");
        assertThat(full.getExtendedValues()).containsKey("weaponKillsGrenade");
        assertThat(full.getWeaponDataStatus()).isEqualTo("present");
        assertThat(usages.findAll())
                .extracting(ActivityWeaponUsage::getActivityParticipantId, ActivityWeaponUsage::getKills,
                        ActivityWeaponUsage::getPrecisionKills)
                .containsExactly(tuple(full.getId(), 4, 2));

        ActivityParticipant slim = row("200");
        assertThat(slim.getCharacterId()).isNull();
        assertThat(slim.getBungieDestinyUserInfo()).isEqualTo(new DestinyUserInfo("m200", 3, "Them"));
        assertThat(slim.getStanding()).isEqualTo(1);
        assertThat(slim.getKills()).isEqualTo(3);
        assertThat(slim.getValues()).isEmpty();
        assertThat(slim.getExtendedValues()).isNull();
        assertThat(slim.getWeaponDataStatus()).isEqualTo("unknown");
    }

    @Test
    void savingTheSameReportTwiceChangesNothing() {
        saveCharacter("100");
        PostGameReport report = report(player("100", "Me", 7), player("200", "Them", 3));

        saveService.saveReport(report);
        List<ActivityParticipant> rows = participants.findAll();
        List<ActivityWeaponUsage> carried = usages.findAll();
        saveService.saveReport(report);

        assertThat(activities.count()).isEqualTo(1);
        assertThat(participants.findAll())
                .usingRecursiveFieldByFieldElementComparatorIgnoringFields("updatedAt")
                .containsExactlyInAnyOrderElementsOf(rows);
        assertThat(usages.findAll())
                .usingRecursiveFieldByFieldElementComparatorIgnoringFields("updatedAt")
                .containsExactlyInAnyOrderElementsOf(carried);
    }

    @Test
    void manySavesOfTheSameNewActivityAtOnceLeaveOneOfEach() throws Exception {
        saveCharacter("100");

        saveAtOnce(report(player("100", "Me", 7), player("200", "Them", 3)));

        assertOneOfEach();
    }

    /** The activity is already there, so only the lock on its row keeps the saves apart. */
    @Test
    void manyReportSavesOfAnActivityKnownFromHistoryLeaveOneOfEach() throws Exception {
        Character mine = saveCharacter("100");
        saveService.saveHistoryPage(mine, page(history("555", values(7))));

        saveAtOnce(report(player("100", "Me", 7), player("200", "Them", 3)));

        assertOneOfEach();
    }

    private void saveAtOnce(PostGameReport report) throws Exception {
        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> saves = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                saves.add(executor.submit(() -> {
                    start.await();
                    saveService.saveReport(report);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> save : saves) {
                save.get();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private void assertOneOfEach() {
        assertThat(activities.count()).isEqualTo(1);
        assertThat(usages.count()).isEqualTo(1);
        assertThat(participants.findAll()).extracting(ActivityParticipant::getBungieCharacterId)
                .containsExactlyInAnyOrder("100", "200");
    }

    @Test
    void onePlayerOnTwoCharactersKeepsTwoRows() {
        saveService.saveReport(report(
                player("100", "m1", "Me", values(1)), player("101", "m1", "Me", values(2))));

        assertThat(participants.findAll())
                .extracting(ActivityParticipant::getBungieCharacterId, ActivityParticipant::getKills)
                .containsExactlyInAnyOrder(tuple("100", 1), tuple("101", 2));
    }

    @Test
    void aFailurePartwayThroughLeavesNothing() {
        saveCharacter("100");
        PostGameReport report = report(player("100", "Me", 7),
                player("200", "m200", "Them", Map.of("kills", new BigDecimal("1e20"))));

        assertThatThrownBy(() -> saveService.saveReport(report)).isInstanceOf(ArithmeticException.class);

        assertThat(activities.count()).isZero();
        assertThat(participants.count()).isZero();
        assertThat(usages.count()).isZero();
        assertThat(weapons.count()).isZero();
    }

    @Test
    void aListedWeaponWithNoKillsIsSavedAndThePlayerIsPresent() {
        saveCharacter("100");

        saveService.saveReport(report(armed(0, List.of(weapon(900L, 0)))));

        assertThat(row("100").getWeaponDataStatus()).isEqualTo("present");
        assertThat(usages.findAll()).extracting(ActivityWeaponUsage::getKills).containsExactly(0);
    }

    @Test
    void noListWithNoKillsIsAConfirmedZero() {
        saveCharacter("100");

        saveService.saveReport(report(armed(0, null)));

        assertThat(row("100").getWeaponDataStatus()).isEqualTo("present");
        assertThat(usages.count()).isZero();
    }

    @Test
    void noListWithKillsIsAbsent() {
        saveCharacter("100");

        saveService.saveReport(report(armed(3, null)));

        assertThat(row("100").getWeaponDataStatus()).isEqualTo("absent");
    }

    @Test
    void anEmptyListWithKillsIsAbsent() {
        saveCharacter("100");

        saveService.saveReport(report(armed(3, List.of())));

        assertThat(row("100").getWeaponDataStatus()).isEqualTo("absent");
    }

    @Test
    void noListWithMissingKillsIsAbsent() {
        saveCharacter("100");

        saveService.saveReport(report(new ReportParticipant("100", "m100", 3, "Me", 1, Map.of(), Map.of(), null)));

        assertThat(row("100").getWeaponDataStatus()).isEqualTo("absent");
    }

    @Test
    void savingTheSameReportTwiceKeepsOneRowPerWeapon() {
        saveCharacter("100");
        PostGameReport report = report(armed(4, List.of(weapon(900L, 3), weapon(800L, 1))));

        saveService.saveReport(report);
        saveService.saveReport(report);

        assertThat(usages.count()).isEqualTo(2);
        assertThat(weapons.count()).isEqualTo(2);
    }

    @Test
    void anUnknownWeaponKeepsItsKillsAndALaterManifestRefreshNamesIt() {
        saveCharacter("100");
        saveService.saveReport(report(armed(4, List.of(weapon(900L, 4)))));
        WeaponDefinition placeholder = weapons.findAll().get(0);
        assertThat(placeholder).extracting(WeaponDefinition::getItemHash, WeaponDefinition::getDisplayName,
                WeaponDefinition::isActive, WeaponDefinition::getManifestVersion)
                .containsExactly(900L, "", false, "placeholder");

        publishManifest(new ManifestWeapon(900L, "Ace", "/icons/900.jpg", "Hand Cannon", 2, 6));

        WeaponDefinition filled = weapons.findAll().get(0);
        assertThat(filled).extracting(WeaponDefinition::getId, WeaponDefinition::getDisplayName,
                WeaponDefinition::isActive).containsExactly(placeholder.getId(), "Ace", true);
        assertThat(usages.findAll())
                .extracting(ActivityWeaponUsage::getWeaponDefinitionId, ActivityWeaponUsage::getKills)
                .containsExactly(tuple(placeholder.getId(), 4));
    }

    @Test
    void aHistoryPageAddsActivitiesAwaitingDetails() {
        Character mine = saveCharacter("100");

        saveService.saveHistoryPage(mine, page(history("556", values(6)), history("555", values(7))));

        assertThat(activities.findAll())
                .extracting(Activity::getBungieInstanceId, Activity::getPgcrStatus, Activity::getReferenceId)
                .containsExactlyInAnyOrder(tuple(555L, "summary_only", 22L), tuple(556L, "summary_only", 22L));
        assertThat(participants.findAll())
                .extracting(ActivityParticipant::getCharacterId, ActivityParticipant::getBungieCharacterId,
                        ActivityParticipant::getKills, ActivityParticipant::getCompleted,
                        ActivityParticipant::getWeaponDataStatus)
                .containsExactlyInAnyOrder(tuple(mine.getId(), "100", 7, true, "unknown"),
                        tuple(mine.getId(), "100", 6, true, "unknown"));
        assertThat(participants.findAll())
                .extracting(ActivityParticipant::getDeaths, ActivityParticipant::getAssists,
                        ActivityParticipant::getScore)
                .containsOnly(tuple(2, 3, 40));
        assertThat(participants.findAll().get(0).getValues()).containsKey("efficiency");
    }

    @Test
    void savingTheSameHistoryPageTwiceChangesNothing() {
        Character mine = saveCharacter("100");
        ActivityHistoryPage page = page(history("555", values(7)));

        saveService.saveHistoryPage(mine, page);
        Long id = row("100").getId();
        saveService.saveHistoryPage(mine, page);

        assertThat(activities.count()).isEqualTo(1);
        assertThat(participants.findAll()).extracting(ActivityParticipant::getId).containsExactly(id);
    }

    @Test
    void historyThenReportEndsWithTheReportData() {
        Character mine = saveCharacter("100");

        saveService.saveHistoryPage(mine, page(history("555", values(6))));
        saveService.saveReport(report(player("100", "Me", 7)));

        assertFullReportData();
    }

    @Test
    void reportThenHistoryKeepsTheReportData() {
        Character mine = saveCharacter("100");

        saveService.saveReport(report(player("100", "Me", 7)));
        saveService.saveHistoryPage(mine, page(history("555", values(6))));

        assertFullReportData();
    }

    @Test
    void historyLinksASlimRowWithoutChangingWhatTheReportSaved() {
        saveService.saveReport(report(player("100", "Me", 7)));
        Long id = row("100").getId();
        Character mine = saveCharacter("100");

        saveService.saveHistoryPage(mine, page(history("555", values(6))));

        ActivityParticipant row = row("100");
        assertThat(row.getId()).isEqualTo(id);
        assertThat(row.getCharacterId()).isEqualTo(mine.getId());
        assertThat(row.getKills()).isEqualTo(7);
        assertThat(row.getValues()).containsKey("efficiency");
        assertThat(row.getWeaponDataStatus()).isEqualTo("unknown");
        assertThat(activities.findAll()).extracting(Activity::getPgcrStatus).containsExactly("complete");
    }

    @Test
    void aLessCompleteReSaveErasesNothing() {
        saveCharacter("100");
        saveService.saveReport(report(new ReportParticipant("100", "m100", 3, "Me", 1, values(4),
                Map.of("weaponKillsGrenade", decimal(1)), List.of(weapon(900L, 3), weapon(800L, 1)))));

        saveService.saveReport(new PostGameReport(
                new ActivityDetails("555", Instant.parse("2026-12-01T10:00:00Z"), 11L, null, 5, null, null), null,
                List.of(new ReportParticipant("100", null, null, null, null, Map.of(), Map.of(),
                        List.of(new ReportWeapon(900L, Map.of()))))));
        assertNothingErased();

        saveService.saveReport(report(new ReportParticipant("100", "m100", 3, "Me", 1, values(4), Map.of(), null)));
        assertNothingErased();
    }

    /** Checked after each sparse save, so a later one can't put back what an earlier one wiped. */
    private void assertNothingErased() {
        ActivityParticipant row = row("100");
        assertThat(List.of(row.getKills(), row.getDeaths(), row.getAssists(), row.getScore()))
                .containsExactly(4, 2, 3, 40);
        assertThat(row.getCompleted()).isTrue();
        assertThat(row.getStanding()).isEqualTo(1);
        assertThat(row.getBungieDestinyUserInfo()).isEqualTo(new DestinyUserInfo("m100", 3, "Me"));
        assertThat(row.getValues()).containsKeys("kills", "efficiency");
        assertThat(row.getExtendedValues()).containsKey("weaponKillsGrenade");
        assertThat(row.getWeaponDataStatus()).isEqualTo("present");
        assertThat(usages.findAll()).extracting(ActivityWeaponUsage::getKills).containsExactlyInAnyOrder(3, 1);
        assertThat(usages.findAll()).allSatisfy(usage ->
                assertThat(usage.getValues()).containsKey("uniqueWeaponKills"));
        assertThat(activities.findAll())
                .extracting(Activity::getReferenceId, Activity::getWasStartedFromBeginning)
                .containsExactly(tuple(22L, true));
        assertThat(activities.findAll().get(0).getModes()).containsExactly(5, 10);
    }

    @Test
    void aReSaveWithAChangedValueUpdatesIt() {
        saveCharacter("100");
        saveService.saveReport(report(armed(4, List.of(weapon(900L, 3)))));

        saveService.saveReport(report(armed(5, List.of(weapon(900L, 5)))));

        assertThat(row("100").getKills()).isEqualTo(5);
        assertThat(row("100").getValues().get("kills")).isEqualByComparingTo("5");
        assertThat(usages.findAll()).extracting(ActivityWeaponUsage::getKills).containsExactly(5);
    }

    @Test
    void aSlimRowBecomesFullOnceItsCharacterIsSaved() {
        PostGameReport report = report(armed(4, List.of(weapon(900L, 4))));
        saveService.saveReport(report);
        Long id = row("100").getId();
        assertThat(usages.count()).isZero();
        Character mine = saveCharacter("100");

        saveService.saveReport(report);

        ActivityParticipant row = row("100");
        assertThat(row.getId()).isEqualTo(id);
        assertThat(row.getCharacterId()).isEqualTo(mine.getId());
        assertThat(row.getValues()).containsKey("efficiency");
        assertThat(row.getWeaponDataStatus()).isEqualTo("present");
        assertThat(usages.count()).isEqualTo(1);
    }

    @Test
    void aPlayerWithNoCharacterIdIsSkipped(CapturedOutput output) {
        PostGameReport report = report(player(null, "m9", "Ghost", values(1)), player("200", "Them", 3));

        saveService.saveReport(report);
        saveService.saveReport(report);

        assertThat(participants.findAll()).extracting(ActivityParticipant::getBungieCharacterId)
                .containsExactly("200");
        assertThat(output.getOut()).containsSubsequence(
                "activity 555: skipping a player with no character ID",
                "activity 555: skipping a player with no character ID");
    }

    @Test
    void aCharacterListedTwiceKeepsTheEntryWithMoreTimePlayed(CapturedOutput output) {
        PostGameReport report = report(timed(9, 100), timed(2, 500), timed(5, 200), player("200", "Them", 3));

        saveService.saveReport(report);
        saveService.saveReport(report);

        assertThat(participants.findAll()).extracting(ActivityParticipant::getKills)
                .containsExactlyInAnyOrder(2, 3);
        String warning = "activity 555: character 100 is listed more than once";
        assertThat(output.getOut().split(warning, -1)).hasSize(5);
    }

    @Test
    void aWeaponWithNoItemHashIsSkipped(CapturedOutput output) {
        saveCharacter("100");

        PostGameReport report = report(armed(4, List.of(
                new ReportWeapon(null, Map.of("uniqueWeaponKills", decimal(1))), weapon(900L, 3))),
                player("200", "Them", 3));

        saveService.saveReport(report);
        saveService.saveReport(report);

        assertThat(participants.count()).isEqualTo(2);
        assertThat(usages.findAll()).extracting(ActivityWeaponUsage::getKills).containsExactly(3);
        assertThat(output.getOut().split("activity 555: skipping a weapon with no item hash", -1)).hasSize(3);
    }

    @Test
    void aRepeatedWeaponKeepsTheEntryWithMoreKills(CapturedOutput output) {
        saveCharacter("100");

        PostGameReport report = report(armed(4, List.of(weapon(900L, 1), weapon(900L, 3), weapon(900L, 2))),
                player("200", "Them", 3));

        saveService.saveReport(report);
        saveService.saveReport(report);

        assertThat(participants.count()).isEqualTo(2);
        assertThat(usages.findAll()).extracting(ActivityWeaponUsage::getKills).containsExactly(3);
        assertThat(output.getOut().split("activity 555: weapon 900 is listed more than once", -1)).hasSize(5);
    }

    private void assertFullReportData() {
        ActivityParticipant row = row("100");
        assertThat(participants.count()).isEqualTo(1);
        assertThat(row.getKills()).isEqualTo(7);
        assertThat(row.getValues().get("kills")).isEqualByComparingTo("7");
        assertThat(row.getExtendedValues()).containsKey("weaponKillsGrenade");
        assertThat(row.getBungieDestinyUserInfo()).isEqualTo(new DestinyUserInfo("m100", 3, "Me"));
        assertThat(row.getWeaponDataStatus()).isEqualTo("present");
        assertThat(activities.findAll()).extracting(Activity::getPgcrStatus).containsExactly("complete");
    }

    private static HistoryActivity history(String instanceId, Map<String, BigDecimal> values) {
        return new HistoryActivity(details(instanceId), values);
    }

    private static ActivityHistoryPage page(HistoryActivity... listed) {
        return new ActivityHistoryPage(List.of(listed), false);
    }

    private static ReportParticipant timed(int kills, int seconds) {
        return player("100", "m100", "Me",
                Map.of("kills", decimal(kills), "timePlayedSeconds", decimal(seconds)));
    }

    private void publishManifest(ManifestWeapon... listed) {
        when(manifestClient.fetchManifest()).thenReturn(new DestinyManifest("v2", "/content/v2.json"));
        when(manifestClient.fetchWeapons("/content/v2.json")).thenReturn(List.of(listed));
        manifestSync.sync();
    }

    private static ReportWeapon weapon(long hash, int kills) {
        return new ReportWeapon(hash, Map.of("uniqueWeaponKills", decimal(kills),
                "uniqueWeaponPrecisionKills", decimal(0)));
    }

    private static ReportParticipant armed(int kills, List<ReportWeapon> carried) {
        return new ReportParticipant("100", "m100", 3, "Me", 1, values(kills), Map.of(), carried);
    }

    private Character saveCharacter(String bungieCharacterId) {
        Character character = new Character();
        character.setLinkedDestinyAccountId(1L);
        character.setDestinyCharacterId(bungieCharacterId);
        return characters.save(character);
    }

    private ActivityParticipant row(String bungieCharacterId) {
        return participants.findAll().stream()
                .filter(participant -> participant.getBungieCharacterId().equals(bungieCharacterId))
                .findFirst()
                .orElseThrow();
    }

    private static ActivityDetails details(String instanceId) {
        return new ActivityDetails(instanceId, Instant.parse("2026-12-01T10:00:00Z"), 11L, 22L, 5,
                List.of(5, 10), false);
    }

    private static PostGameReport report(ReportParticipant... players) {
        return new PostGameReport(details("555"), true, Arrays.asList(players));
    }

    private static Map<String, BigDecimal> values(int kills) {
        return Map.of("kills", decimal(kills), "deaths", decimal(2), "assists", decimal(3),
                "score", decimal(40), "completed", decimal(1), "efficiency", new BigDecimal("2.5"));
    }

    private static BigDecimal decimal(int value) {
        return new BigDecimal(value + ".0");
    }

    private static ReportParticipant player(String characterId, String name, int kills) {
        return player(characterId, "m" + characterId, name, values(kills));
    }

    private static ReportParticipant player(String characterId, String membershipId, String name,
            Map<String, BigDecimal> values) {
        return new ReportParticipant(characterId, membershipId, 3, name, 1, values,
                Map.of("weaponKillsGrenade", decimal(1)),
                List.of(new ReportWeapon(900L, Map.of("uniqueWeaponKills", decimal(4),
                        "uniqueWeaponPrecisionKills", decimal(2)))));
    }
}
