package com.ghostprotocol.backend.ingestion;

import com.ghostprotocol.backend.guardian.GuardianSyncSucceeded;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Runs the history sync in the background after a successful Guardian sync,
 * one at a time. No retries: the next login is the retry.
 */
@Component
@ConditionalOnProperty(prefix = "app.history-sync", name = "enabled", matchIfMissing = true)
class HistorySyncListener {

    private static final Logger log = LoggerFactory.getLogger(HistorySyncListener.class);

    private final HistorySyncService historySync;
    /** Not a bean: an Executor bean of our own would stop Spring Boot creating applicationTaskExecutor. */
    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

    HistorySyncListener(HistorySyncService historySync) {
        this.historySync = historySync;
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("history-sync-");
        executor.initialize();
    }

    @EventListener
    void onGuardianSyncSucceeded(GuardianSyncSucceeded event) {
        try {
            executor.execute(() -> sync(event.userId()));
        } catch (TaskRejectedException e) {
            log.warn("History sync not queued for userId={}, the queue is full or shutting down; the next login will retry", event.userId());
        }
    }

    private void sync(Long userId) {
        try {
            historySync.sync(userId);
        } catch (RuntimeException e) {
            // The message only: neither it nor the log may carry an access token.
            log.error("History sync failed for userId={}: {}", userId, e.toString());
        }
    }

    @PreDestroy
    void stop() {
        executor.shutdown();
    }
}
