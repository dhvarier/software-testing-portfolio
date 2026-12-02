package de.campusshop.dispatch.config;

import com.sun.net.httpserver.HttpServer;
import de.campusshop.dispatch.client.RestTariffClient;
import de.campusshop.dispatch.mapper.ManifestMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests the real timeout configuration from TariffClientConfig against a real local HTTP server that
 * accepts the connection but answers slowly. short timeout keeps the test fast.
 */
class TariffClientTimeoutTest {

    private static final int TIMEOUT_MS = 300;
    private static final String BODY = """
            {"tariffCode":"TRF-1","serviceName":"Standard","baseFee":4.50,"pricePerKg":1.20,"fuelSurchargeRate":0.10,"transitDays":2}
            """;

    private HttpServer server;
    private volatile int responseDelayMs;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/tariffs/", exchange -> {
            try {
                Thread.sleep(responseDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = BODY.getBytes(StandardCharsets.UTF_8);
            try {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            } catch (IOException clientAlreadyGaveUp) {
                // expected when the client has timed out and closed the connection
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private RestTariffClient clientWithTimeout(int timeoutMs) {
        String url = "http://localhost:" + server.getAddress().getPort();
        RestClient restClient = new TariffClientConfig()
                .tariffRestClient(RestClient.builder(), new TariffServiceProperties("rest", url, timeoutMs));
        return new RestTariffClient(restClient, new ManifestMapper());
    }

    @Test
    void answerWithinTheTimeoutIsUsed() {
        responseDelayMs = 50;

        assertThat(clientWithTimeout(TIMEOUT_MS).findTariff("TRF-1")).isPresent();
    }

    @Test
    void hangingServiceIsAbandonedAfterTheReadTimeout() {
        responseDelayMs = 3_000;
        RestTariffClient client = clientWithTimeout(TIMEOUT_MS);

        long start = System.nanoTime();
        boolean present = client.findTariff("TRF-1").isPresent();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        System.out.printf("TIMEOUT RESULT single lookup, timeout %d ms, elapsed %d ms%n", TIMEOUT_MS, elapsedMs);
        assertThat(present).isFalse();
        assertThat(elapsedMs).isGreaterThanOrEqualTo(TIMEOUT_MS - 50L).isLessThan(TIMEOUT_MS + 1_000L);
    }

    @Test
    void tenSequentialLookupsAgainstHangingServiceEachWaitForTheTimeout() {
        responseDelayMs = 3_000;
        RestTariffClient client = clientWithTimeout(TIMEOUT_MS);

        long start = System.nanoTime();
        int unrated = 0;
        for (int i = 1; i <= 10; i++) {
            if (client.findTariff("TRF-" + i).isEmpty()) {
                unrated++;
            }
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        System.out.printf("TIMEOUT RESULT ten sequential lookups, timeout %d ms, elapsed %d ms, unrated %d%n",
                TIMEOUT_MS, elapsedMs, unrated);
        assertThat(unrated).isEqualTo(10);
        assertThat(elapsedMs).isGreaterThanOrEqualTo(10L * (TIMEOUT_MS - 50));
    }
}
