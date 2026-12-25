package com.ghostprotocol.backend.weapon;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.time.Instant;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

/** The startup check switched on, against a Bungie that answers 404 to everything. */
@SpringBootTest(properties = "app.manifest-sync.enabled=true")
@ExtendWith(OutputCaptureExtension.class)
class ManifestStartupSyncTest {

    private static final String WARNING = "Destiny manifest sync failed";

    private static final WireMockServer bungie = new WireMockServer(wireMockConfig().dynamicPort());

    @DynamicPropertySource
    static void bungieUrl(DynamicPropertyRegistry registry) {
        bungie.start();
        registry.add("bungie.base-url", bungie::baseUrl);
    }

    @AfterAll
    static void stopBungie() {
        bungie.stop();
    }

    @Autowired
    private ApplicationContext context;

    @Test
    void theAppStillStartsWhenTheStartupSyncFails(CapturedOutput output) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (!output.getAll().contains(WARNING) && Instant.now().isBefore(deadline)) {
            Thread.sleep(50);
        }

        assertThat(output.getAll()).containsOnlyOnce(WARNING);
        assertThat(context.getBean(ManifestSyncService.class)).isNotNull();
    }
}
