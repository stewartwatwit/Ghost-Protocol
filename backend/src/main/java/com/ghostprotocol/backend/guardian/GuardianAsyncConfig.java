package com.ghostprotocol.backend.guardian;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/** Pool size and queue are set under spring.task.execution in application.yml. */
@Configuration
@EnableAsync
class GuardianAsyncConfig {
}
