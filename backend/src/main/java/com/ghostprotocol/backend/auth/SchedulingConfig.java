package com.ghostprotocol.backend.auth;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Isolated from BackendApplication so tests can disable the real timer
 * (app.scheduling.enabled=false in the test application.yml) while
 * TokenRefreshJob still exists as a bean its tests can call directly —
 * otherwise the job's @Scheduled fixedRate method would fire for real,
 * concurrently with test assertions, against the same mocked repository.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", matchIfMissing = true)
class SchedulingConfig {
}
