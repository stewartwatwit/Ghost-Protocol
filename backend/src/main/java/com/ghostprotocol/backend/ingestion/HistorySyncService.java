package com.ghostprotocol.backend.ingestion;

import com.ghostprotocol.backend.activity.ActivitySaveService;
import com.ghostprotocol.backend.auth.AccessTokenService;
import com.ghostprotocol.backend.bungie.ActivityHistoryPage;
import com.ghostprotocol.backend.bungie.BungieActivityClient;
import com.ghostprotocol.backend.bungie.HistoryActivity;
import com.ghostprotocol.backend.guardian.MainAccountCharacter;
import com.ghostprotocol.backend.guardian.MainAccountCharacterLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;

/**
 * Saves the activity history of every character on a user's main account,
 * newest first, keeping a checkpoint per character so a cut-off run carries
 * on. Not transactional: no transaction is open during a Bungie call.
 */
@Service
public class HistorySyncService {

    private static final Logger log = LoggerFactory.getLogger(HistorySyncService.class);

    private final MainAccountCharacterLookup characterLookup;
    private final AccessTokenService accessTokenService;
    private final BungieActivityClient bungieActivityClient;
    private final ActivitySaveService activitySaveService;
    private final SyncCheckpointRepository checkpointRepository;

    public HistorySyncService(MainAccountCharacterLookup characterLookup, AccessTokenService accessTokenService,
            BungieActivityClient bungieActivityClient, ActivitySaveService activitySaveService,
            SyncCheckpointRepository checkpointRepository) {
        this.characterLookup = characterLookup;
        this.accessTokenService = accessTokenService;
        this.bungieActivityClient = bungieActivityClient;
        this.activitySaveService = activitySaveService;
        this.checkpointRepository = checkpointRepository;
    }

    public void sync(Long userId) {
        characterLookup.charactersOf(userId).forEach(character -> syncCharacter(userId, character));
    }

    /** A character deleted at any point ends its own run only. */
    private void syncCharacter(Long userId, MainAccountCharacter target) {
        Long characterId = target.character().getId();
        try {
            syncExistingCharacter(userId, target);
        } catch (RuntimeException e) {
            if (characterLookup.exists(characterId)) {
                throw e;
            }
            log.info("History sync stopped for characterId={}: the character was deleted", characterId);
        }
    }

    /** A failure is recorded on the character's checkpoint rather than thrown. */
    private void syncExistingCharacter(Long userId, MainAccountCharacter target) {
        Long characterId = target.character().getId();
        SyncCheckpoint checkpoint = checkpointRepository.findByCharacterId(characterId)
                .orElseGet(() -> new SyncCheckpoint(characterId));
        checkpoint.setStatus(SyncStatus.in_progress);
        save(checkpoint);
        try {
            if (checkpoint.isBackfillComplete()) {
                catchUp(userId, target, checkpoint);
            } else {
                backfill(userId, target, checkpoint);
            }
            checkpoint.setStatus(SyncStatus.idle);
            checkpoint.setLastSyncedAt(Instant.now());
            checkpoint.setLastError(null);
            checkpoint.setConsecutiveErrorCount(0);
            checkpoint.setBackfillComplete(true);
        } catch (RuntimeException e) {
            if (!characterLookup.exists(characterId)) {
                throw e;
            }
            // The message only: neither it nor the log may carry an access token.
            String reason = e.toString();
            log.warn("History sync failed for characterId={}: {}", characterId, reason);
            checkpoint.setStatus(SyncStatus.error);
            checkpoint.setLastError(reason);
            checkpoint.setConsecutiveErrorCount(checkpoint.getConsecutiveErrorCount() + 1);
        }
        save(checkpoint);
    }

    /** From the last page recorded, which is read again, to the end of the history. */
    private void backfill(Long userId, MainAccountCharacter target, SyncCheckpoint checkpoint) {
        for (int page = checkpoint.getFurthestPageScanned(); ; page++) {
            ActivityHistoryPage history = savePage(userId, target, page);
            if (history.end()) {
                return;
            }
            if (checkpoint.getNewestPeriodSeen() == null) {
                checkpoint.setNewestPeriodSeen(history.activities().stream()
                        .map(activity -> activity.activity().period())
                        .max(Comparator.naturalOrder())
                        .orElse(null));
            }
            checkpoint.setFurthestPageScanned(page);
            save(checkpoint);
        }
    }

    /**
     * From page 0 to the first page that reaches back to the newest period
     * already seen, or to the end of the history. The newest period moves on
     * only if the whole run succeeds, so a failed one leaves no gap behind it.
     */
    private void catchUp(Long userId, MainAccountCharacter target, SyncCheckpoint checkpoint) {
        Instant seen = checkpoint.getNewestPeriodSeen();
        Instant newest = seen;
        boolean reachedSeen = false;
        for (int page = 0; !reachedSeen; page++) {
            ActivityHistoryPage history = savePage(userId, target, page);
            if (history.end()) {
                break;
            }
            for (HistoryActivity activity : history.activities()) {
                Instant period = activity.activity().period();
                reachedSeen |= seen != null && !period.isAfter(seen);
                if (newest == null || period.isAfter(newest)) {
                    newest = period;
                }
            }
        }
        checkpoint.setNewestPeriodSeen(newest);
    }

    private ActivityHistoryPage savePage(Long userId, MainAccountCharacter target, int page) {
        ActivityHistoryPage history = bungieActivityClient.fetchActivityHistory(
                target.membershipType(), target.destinyMembershipId(),
                target.character().getDestinyCharacterId(), page, accessTokenService.accessTokenFor(userId));
        requireCharacter(target.character().getId());
        history.activities().forEach(activity -> saveActivity(target, activity));
        return history;
    }

    /** Skips an activity whose own data can't be saved; any other failure is thrown. */
    private void saveActivity(MainAccountCharacter target, HistoryActivity activity) {
        try {
            activitySaveService.saveHistoryActivity(target.character(), activity);
        } catch (ArithmeticException | NumberFormatException | DataIntegrityViolationException e) {
            // In Postgres, saving for a deleted character breaks a foreign key.
            requireCharacter(target.character().getId());
            log.warn("Skipping activity instanceId={}, its data can't be saved: {}",
                    activity.activity().instanceId(), e.toString());
        }
    }

    /** Not saved once its character is deleted, which would bring the deleted row back. */
    private void save(SyncCheckpoint checkpoint) {
        requireCharacter(checkpoint.getCharacterId());
        checkpointRepository.save(checkpoint);
    }

    private void requireCharacter(Long characterId) {
        if (!characterLookup.exists(characterId)) {
            throw new IllegalStateException("characterId=" + characterId + " no longer exists");
        }
    }
}
