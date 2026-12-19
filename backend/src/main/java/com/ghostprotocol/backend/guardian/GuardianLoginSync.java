package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.auth.AccessTokenService;
import com.ghostprotocol.backend.auth.User;
import com.ghostprotocol.backend.auth.UserLoggedInEvent;
import com.ghostprotocol.backend.auth.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Runs the Guardian sync in the background after every committed login, so a
 * Bungie problem can never block signing in. No retries: the next login is
 * the retry. Deliberately not transactional, so no database transaction is
 * open during the Bungie calls.
 */
@Component
public class GuardianLoginSync {

    private static final Logger log = LoggerFactory.getLogger(GuardianLoginSync.class);

    private final UserRepository userRepository;
    private final AccessTokenService accessTokenService;
    private final GuardianSyncService guardianSyncService;

    GuardianLoginSync(
            UserRepository userRepository,
            AccessTokenService accessTokenService,
            GuardianSyncService guardianSyncService) {
        this.userRepository = userRepository;
        this.accessTokenService = accessTokenService;
        this.guardianSyncService = guardianSyncService;
    }

    @Async("applicationTaskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onLogin(UserLoggedInEvent event) {
        try {
            User user = userRepository.findById(event.userId())
                    .orElseThrow(() -> new IllegalStateException("User not found: " + event.userId()));
            guardianSyncService.sync(user, accessTokenService.accessTokenFor(event.userId()));
        } catch (RuntimeException e) {
            log.error("Guardian sync failed for userId={}", event.userId(), e);
        }
    }
}
