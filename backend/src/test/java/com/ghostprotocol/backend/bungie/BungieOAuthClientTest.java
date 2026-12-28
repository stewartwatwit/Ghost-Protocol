package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.web.client.RestClientException;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Covers a reply that starts and then goes silent. Uses the JDK's HttpServer
 * because WireMock's delays all hold back the headers too.
 */
class BungieOAuthClientTest {

    @Test
    // A blocked HttpURLConnection read ignores interrupts, so the limit needs its own thread.
    @Timeout(value = 8, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void replyThatStallsPartwayGivesUp() throws Exception {
        CountDownLatch testDone = new CountDownLatch(1);
        HttpServer bungie = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        bungie.createContext("/platform/app/oauth/token/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write("{\"access_token\":".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            try {
                testDone.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        bungie.start();
        try {
            BungieOAuthClient client = new BungieOAuthClient(
                    "http://localhost:" + bungie.getAddress().getPort(),
                    "test-client-id", "test-client-secret", "test-api-key", "https://localhost:8443/callback",
                    Duration.ofSeconds(1), Duration.ofSeconds(1), new ObjectMapper());

            assertThatThrownBy(() -> client.refreshAccessToken("refresh-token"))
                    .isInstanceOf(RestClientException.class)
                    .hasRootCauseInstanceOf(SocketTimeoutException.class);
        } finally {
            testDone.countDown();
            bungie.stop(0);
        }
    }
}
