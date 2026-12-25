package com.ghostprotocol.backend.weapon;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Checks the manifest once per startup, in the background. A failure is only
 * logged: the next startup is the retry, and nothing else waits on this.
 */
@Component
@ConditionalOnProperty(prefix = "app.manifest-sync", name = "enabled", matchIfMissing = true)
class ManifestStartupSync {

    private static final Logger log = LoggerFactory.getLogger(ManifestStartupSync.class);

    private final ManifestSyncService syncService;

    ManifestStartupSync(ManifestSyncService syncService) {
        this.syncService = syncService;
    }

    @Async("applicationTaskExecutor")
    @EventListener(ApplicationReadyEvent.class)
    public void syncOnStartup() {
        try {
            syncService.sync();
        } catch (RuntimeException e) {
            log.warn("Destiny manifest sync failed; it will be tried again at the next startup", e);
        }
    }
}
