package de.campusshop.dispatch.client;

import com.sun.net.httpserver.HttpServer;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests the real RestTariffClient against a tiny local HTTP server (JDK built-in, random port,
 * no extra dependency, no Docker, never the real tariff service).
 */
class RestTariffClientTest {

    private static final String TARIFF_JSON = """
            {"tariffCode":"TRF-1","serviceName":"Standard","baseFee":4.50,
             "pricePerKg":1.20,"fuelSurchargeRate":0.10,"transitDays":3,"somethingNew":"ignored"}""";

    private HttpServer server;
    private final AtomicReference<String> requestedPath = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void stub(String path, int status, String body, long delayMs) {
        server.createContext(path, exchange -> {
            requestedPath.set(exchange.getRequestURI().getPath());
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
            exchange.close();
        });
    }

    private RestTariffClient clientFor(int port, int timeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(timeoutMs));
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        RestClient restClient = RestClient.builder()
                .baseUrl("http://127.0.0.1:" + port)
                .requestFactory(factory)
                .build();
        return new RestTariffClient(restClient, new ManifestMapper());
    }

    private RestTariffClient client() {
        return clientFor(server.getAddress().getPort(), 500);
    }

    @Test
    void http200IsMappedToATariff() {
        stub("/tariffs/TRF-1", 200, TARIFF_JSON, 0);

        Optional<Tariff> result = client().findTariff("TRF-1");

        assertThat(result).isPresent();
        Tariff tariff = result.get();
        assertThat(tariff.code()).isEqualTo("TRF-1");
        assertThat(tariff.serviceName()).isEqualTo("Standard");
        assertThat(tariff.baseFee()).isEqualByComparingTo("4.50");
        assertThat(tariff.pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(tariff.fuelSurchargeRate()).isEqualByComparingTo("0.10");
        assertThat(requestedPath.get()).isEqualTo("/tariffs/TRF-1");
    }

    @Test
    void http404IsEmptyNotAnException() {
        stub("/tariffs/TRF-404", 404, "", 0);

        assertThat(client().findTariff("TRF-404")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503})
    void http5xxIsEmptyNotAnException(int status) {
        stub("/tariffs/TRF-1", status, "{\"error\":\"boom\"}", 0);

        assertThat(client().findTariff("TRF-1")).isEmpty();
    }

    @Test
    void slowResponseTimesOutAndIsEmpty() {
        stub("/tariffs/TRF-1", 200, TARIFF_JSON, 1500);

        assertThat(clientFor(server.getAddress().getPort(), 300).findTariff("TRF-1")).isEmpty();
    }

    @Test
    void emptyBodyIsEmpty() {
        stub("/tariffs/TRF-1", 200, "", 0);

        assertThat(client().findTariff("TRF-1")).isEmpty();
    }

    @Test
    void unreadableJsonIsEmpty() {
        stub("/tariffs/TRF-1", 200, "this is not json", 0);

        assertThat(client().findTariff("TRF-1")).isEmpty();
    }

    @Test
    void connectionRefusedIsEmpty() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        assertThat(clientFor(closedPort, 300).findTariff("TRF-1")).isEmpty();
    }
}
