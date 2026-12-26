package com.ghostprotocol.backend.activity;

import com.ghostprotocol.backend.bungie.ActivityDetails;
import com.ghostprotocol.backend.bungie.ActivityHistoryPage;
import com.ghostprotocol.backend.bungie.HistoryActivity;
import com.ghostprotocol.backend.bungie.PostGameReport;
import com.ghostprotocol.backend.bungie.ReportParticipant;
import com.ghostprotocol.backend.bungie.ReportWeapon;
import com.ghostprotocol.backend.guardian.Character;
import com.ghostprotocol.backend.guardian.CharacterRepository;
import com.ghostprotocol.backend.weapon.WeaponDefinitionLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Saves what the bungie module fetched. Every save can be repeated, by any
 * number of syncs: it adds and updates, and never erases. It never calls
 * Bungie, so no transaction is open during a request.
 *
 * <p>Participant rows are only ever written while their activity's row is
 * locked, so two saves can't both add the same one.
 */
@Service
public class ActivitySaveService {

    private static final Logger log = LoggerFactory.getLogger(ActivitySaveService.class);

    private final ActivityRepository activityRepository;
    private final ActivityParticipantRepository participantRepository;
    private final CharacterRepository characterRepository;

    private final ActivityWeaponUsageRepository usageRepository;
    private final WeaponDefinitionLookup weaponLookup;

    ActivitySaveService(ActivityRepository activityRepository,
            ActivityParticipantRepository participantRepository, ActivityWeaponUsageRepository usageRepository,
            CharacterRepository characterRepository, WeaponDefinitionLookup weaponLookup) {
        this.usageRepository = usageRepository;
        this.weaponLookup = weaponLookup;
        this.activityRepository = activityRepository;
        this.participantRepository = participantRepository;
        this.characterRepository = characterRepository;
    }

    /**
     * Saves one page of the character's history, so its activities can be shown
     * before their reports are fetched. It only fills in what is still empty,
     * so it never overwrites a report.
     */
    @Transactional
    public void saveHistoryPage(Character character, ActivityHistoryPage page) {
        // Activities are locked in instance ID order, so overlapping pages can't deadlock.
        page.activities().stream()
                .sorted(Comparator.comparing(history -> Long.valueOf(history.activity().instanceId())))
                .forEach(history -> saveHistoryActivity(character, history));
    }

    /** Saves one report completely or not at all. */
    @Transactional
    public void saveReport(PostGameReport report) {
        Activity activity = lockActivity(report.activity());
        applyReport(activity, report);
        List<ReportParticipant> players = usablePlayers(report);

        Map<String, Long> savedCharacters = characterRepository
                .findByDestinyCharacterIdIn(players.stream().map(ReportParticipant::characterId).toList())
                .stream()
                .collect(Collectors.toMap(Character::getDestinyCharacterId, Character::getId, (first, other) -> first));
        Map<String, ActivityParticipant> rows = rowsOf(activity);
        // Looked up in one go, so placeholders are all added in one ordered pass.
        Map<Long, Long> weaponIds = weaponLookup.idsByItemHash(players.stream()
                .filter(player -> savedCharacters.containsKey(player.characterId()) && player.weapons() != null)
                .flatMap(player -> player.weapons().stream())
                .map(ReportWeapon::referenceId)
                .distinct()
                .toList());

        for (ReportParticipant player : players) {
            ActivityParticipant row = rows.computeIfAbsent(player.characterId(),
                    characterId -> new ActivityParticipant(activity.getId(), characterId));
            applyHeadline(row, player);
            Long characterId = savedCharacters.get(player.characterId());
            if (characterId != null) {
                row.setCharacterId(characterId);
                applyFull(row, player);
                applyWeaponStatus(row, player);
            }
            row = participantRepository.save(row);
            if (characterId != null) {
                saveWeapons(row, player, weaponIds);
            }
        }
        activity.setPgcrStatus(Activity.COMPLETE);
    }

    private void saveHistoryActivity(Character character, HistoryActivity history) {
        ActivityDetails details = history.activity();
        Activity activity = lockActivity(details);
        if (activity.getReferenceId() == null) {
            activity.setReferenceId(details.referenceId());
        }
        if (activity.getModes() == null && details.modes() != null) {
            activity.setModes(details.modes().toArray(new Integer[0]));
        }
        ActivityParticipant row = rowsOf(activity).computeIfAbsent(character.getDestinyCharacterId(),
                characterId -> new ActivityParticipant(activity.getId(), characterId));
        row.setCharacterId(character.getId());
        fillEmpty(row, history.values());
        participantRepository.save(row);
    }

    private static void fillEmpty(ActivityParticipant row, Map<String, BigDecimal> values) {
        BigDecimal completed = values.get("completed");
        if (row.getCompleted() == null && completed != null) {
            row.setCompleted(completed.signum() != 0);
        }
        if (row.getKills() == null) {
            row.setKills(toIntOrNull(values.get("kills")));
        }
        if (row.getDeaths() == null) {
            row.setDeaths(toIntOrNull(values.get("deaths")));
        }
        if (row.getAssists() == null) {
            row.setAssists(toIntOrNull(values.get("assists")));
        }
        if (row.getScore() == null) {
            row.setScore(toIntOrNull(values.get("score")));
        }
        row.setValues(merged(values, row.getValues()));
    }

    /**
     * The report's players, one per character and one entry per weapon. Each
     * odd entry is logged every time it turns up.
     */
    private static List<ReportParticipant> usablePlayers(PostGameReport report) {
        String instanceId = report.activity().instanceId();
        Map<String, ReportParticipant> byCharacter = new LinkedHashMap<>();
        for (ReportParticipant player : report.players()) {
            if (player.characterId() == null) {
                log.warn("activity {}: skipping a player with no character ID", instanceId);
                continue;
            }
            byCharacter.merge(player.characterId(), player, (kept, other) -> {
                log.warn("activity {}: character {} is listed more than once, keeping the entry with more time played",
                        instanceId, kept.characterId());
                return hasMore(other.values(), kept.values(), "timePlayedSeconds") ? other : kept;
            });
        }
        return byCharacter.values().stream()
                .map(player -> withUsableWeapons(instanceId, player))
                .toList();
    }

    private static ReportParticipant withUsableWeapons(String instanceId, ReportParticipant player) {
        if (player.weapons() == null) {
            return player;
        }
        Map<Long, ReportWeapon> byHash = new LinkedHashMap<>();
        for (ReportWeapon weapon : player.weapons()) {
            if (weapon.referenceId() == null) {
                log.warn("activity {}: skipping a weapon with no item hash", instanceId);
                continue;
            }
            byHash.merge(weapon.referenceId(), weapon, (kept, other) -> {
                log.warn("activity {}: weapon {} is listed more than once, keeping the entry with more kills",
                        instanceId, kept.referenceId());
                return hasMore(other.values(), kept.values(), "uniqueWeaponKills") ? other : kept;
            });
        }
        Collection<ReportWeapon> weapons = byHash.values();
        return new ReportParticipant(player.characterId(), player.membershipId(), player.membershipType(),
                player.displayName(), player.standing(), player.values(), player.extendedValues(),
                List.copyOf(weapons));
    }

    /** Whether the first has more of the stat; a missing one counts as least. */
    private static boolean hasMore(Map<String, BigDecimal> first, Map<String, BigDecimal> second, String stat) {
        BigDecimal candidate = first.get(stat);
        BigDecimal current = second.get(stat);
        return candidate != null && (current == null || candidate.compareTo(current) > 0);
    }

    private Activity lockActivity(ActivityDetails details) {
        Long instanceId = Long.valueOf(details.instanceId());
        activityRepository.insertIfMissing(instanceId, details.directorActivityHash(), details.mode(),
                details.period(), Boolean.TRUE.equals(details.isPrivate()));
        return activityRepository.findByBungieInstanceId(instanceId);
    }

    private static void applyReport(Activity activity, PostGameReport report) {
        ActivityDetails details = report.activity();
        activity.setActivityHash(details.directorActivityHash());
        activity.setMode(details.mode());
        activity.setPeriod(details.period());
        if (details.referenceId() != null) {
            activity.setReferenceId(details.referenceId());
        }
        if (details.modes() != null) {
            activity.setModes(details.modes().toArray(new Integer[0]));
        }
        if (details.isPrivate() != null) {
            activity.setPrivate(details.isPrivate());
        }
        if (report.activityWasStartedFromBeginning() != null) {
            activity.setWasStartedFromBeginning(report.activityWasStartedFromBeginning());
        }
    }

    private Map<String, ActivityParticipant> rowsOf(Activity activity) {
        return participantRepository.findByActivityId(activity.getId()).stream()
                .collect(Collectors.toMap(ActivityParticipant::getBungieCharacterId, Function.identity()));
    }

    /** What every row has, slim or full. */
    private static void applyHeadline(ActivityParticipant row, ReportParticipant player) {
        row.setBungieDestinyUserInfo(identity(row.getBungieDestinyUserInfo(), player));
        if (player.standing() != null) {
            row.setStanding(player.standing());
        }
        applyPromoted(row, player.values());
    }

    private static DestinyUserInfo identity(DestinyUserInfo saved, ReportParticipant player) {
        DestinyUserInfo old = saved == null ? new DestinyUserInfo(null, null, null) : saved;
        return new DestinyUserInfo(
                player.membershipId() == null ? old.membershipId() : player.membershipId(),
                player.membershipType() == null ? old.membershipType() : player.membershipType(),
                player.displayName() == null ? old.displayName() : player.displayName());
    }

    private static void applyPromoted(ActivityParticipant row, Map<String, BigDecimal> values) {
        BigDecimal completed = values.get("completed");
        if (completed != null) {
            row.setCompleted(completed.signum() != 0);
        }
        if (values.containsKey("kills")) {
            row.setKills(toInt(values.get("kills")));
        }
        if (values.containsKey("deaths")) {
            row.setDeaths(toInt(values.get("deaths")));
        }
        if (values.containsKey("assists")) {
            row.setAssists(toInt(values.get("assists")));
        }
        if (values.containsKey("score")) {
            row.setScore(toInt(values.get("score")));
        }
    }

    private static void applyFull(ActivityParticipant row, ReportParticipant player) {
        row.setValues(merged(row.getValues(), player.values()));
        row.setExtendedValues(merged(row.getExtendedValues(), player.extendedValues()));
    }

    /**
     * No list, or an empty one, still says something when the player has no
     * kills: a confirmed zero. A row that once had data keeps saying so.
     */
    private static void applyWeaponStatus(ActivityParticipant row, ReportParticipant player) {
        if (ActivityParticipant.PRESENT.equals(row.getWeaponDataStatus())) {
            return;
        }
        boolean listed = player.weapons() != null && !player.weapons().isEmpty();
        BigDecimal kills = player.values().get("kills");
        boolean noKills = kills != null && kills.signum() == 0;
        row.setWeaponDataStatus(listed || noKills ? ActivityParticipant.PRESENT : ActivityParticipant.ABSENT);
    }

    private void saveWeapons(ActivityParticipant row, ReportParticipant player, Map<Long, Long> weaponIds) {
        if (player.weapons() == null) {
            return;
        }
        Map<Long, ActivityWeaponUsage> saved = usageRepository.findByActivityParticipantId(row.getId()).stream()
                .collect(Collectors.toMap(ActivityWeaponUsage::getWeaponDefinitionId, Function.identity()));
        for (ReportWeapon weapon : player.weapons()) {
            ActivityWeaponUsage usage = saved.computeIfAbsent(weaponIds.get(weapon.referenceId()),
                    weaponId -> new ActivityWeaponUsage(row.getId(), weaponId));
            BigDecimal kills = weapon.values().get("uniqueWeaponKills");
            if (kills != null) {
                usage.setKills(toInt(kills));
            }
            BigDecimal precisionKills = weapon.values().get("uniqueWeaponPrecisionKills");
            if (precisionKills != null) {
                usage.setPrecisionKills(toInt(precisionKills));
            }
            usage.setValues(merged(usage.getValues(), weapon.values()));
            usageRepository.save(usage);
        }
    }

    /** The saved stats with the new ones over them. A new map, so Hibernate sees the change. */
    private static Map<String, BigDecimal> merged(Map<String, BigDecimal> saved, Map<String, BigDecimal> incoming) {
        Map<String, BigDecimal> result = new HashMap<>();
        if (saved != null) {
            result.putAll(saved);
        }
        result.putAll(incoming);
        return result;
    }

    private static Integer toIntOrNull(BigDecimal value) {
        return value == null ? null : toInt(value);
    }

    /** Bungie sends every stat as a decimal; one too big for the column fails the save. */
    private static int toInt(BigDecimal value) {
        return value.setScale(0, RoundingMode.HALF_UP).intValueExact();
    }
}
