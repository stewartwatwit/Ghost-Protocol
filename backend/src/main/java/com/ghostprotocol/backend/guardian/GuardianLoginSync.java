package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.auth.AccessTokenService;
import com.ghostprotocol.backend.auth.User;
import com.ghostprotocol.backend.auth.UserLoggedInEvent;
import com.ghostprotocol.backend.auth.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;

/**
 * Runs the Guardian sync in the background after every committed login, so a
 * Bungie problem can never block signing in. No retries: the next login is
 * the retry. The sync's state is saved as pending inside the login
 * transaction (so a rolled-back login leaves no row and starts nothing); the
 * background run itself is deliberately not transactional, so no database
 * transaction is open during the Bungie calls.
 */
@Component
public class GuardianLoginSync {

    private static final Logger log = LoggerFactory.getLogger(GuardianLoginSync.class);

    private final UserRepository userRepository;
    private final AccessTokenService accessTokenService;
    private final GuardianSyncService guardianSyncService;
    private final GuardianSyncRepository syncRepository;
    private final ApplicationEventPublisher eventPublisher;

    GuardianLoginSync(
            UserRepository userRepository,
            AccessTokenService accessTokenService,
            GuardianSyncService guardianSyncService,
            GuardianSyncRepository syncRepository,
            ApplicationEventPublisher eventPublisher) {
        this.userRepository = userRepository;
        this.accessTokenService = accessTokenService;
        this.guardianSyncService = guardianSyncService;
        this.syncRepository = syncRepository;
        this.eventPublisher = eventPublisher;
    }

    /** Runs synchronously inside the login transaction. */
    @EventListener
    public void onLogin(UserLoggedInEvent event) {
        Instant now = Instant.now();
        GuardianSync row = syncRepository.findByUserId(event.userId()).orElseGet(GuardianSync::new);
        if (row.isRunningAt(now)) {
            return; // the running sync is enough
        }
        row.setUserId(event.userId());
        row.setStatus(GuardianSyncStatus.pending);
        row.setStartedAt(now);
        row.setFinishedAt(null);
        syncRepository.save(row);
        eventPublisher.publishEvent(new GuardianSyncRequested(event.userId()));
    }

    @Async("applicationTaskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void runSync(GuardianSyncRequested event) {
        GuardianSyncStatus outcome;
        try {
            User user = userRepository.findById(event.userId())
                    .orElseThrow(() -> new IllegalStateException("User not found: " + event.userId()));
            guardianSyncService.sync(user, accessTokenService.accessTokenFor(event.userId()));
            outcome = GuardianSyncStatus.succeeded;
        } catch (RuntimeException e) {
            log.error("Guardian sync failed for userId={}", event.userId(), e);
            outcome = GuardianSyncStatus.failed;
        }
        recordOutcome(event.userId(), outcome);
        if (outcome == GuardianSyncStatus.succeeded) {
            announceSuccess(event.userId());
        }
    }

    /** A listener's problem is only logged: the saved outcome stands. */
    private void announceSuccess(Long userId) {
        try {
            eventPublisher.publishEvent(new GuardianSyncSucceeded(userId));
        } catch (RuntimeException e) {
            log.error("Couldn't announce the Guardian sync for userId={}: {}", userId, e.toString());
        }
    }

    private void recordOutcome(Long userId, GuardianSyncStatus outcome) {
        syncRepository.findByUserId(userId).ifPresent(row -> {
            row.setStatus(outcome);
            row.setFinishedAt(Instant.now());
            syncRepository.save(row);
        });
    }
}
