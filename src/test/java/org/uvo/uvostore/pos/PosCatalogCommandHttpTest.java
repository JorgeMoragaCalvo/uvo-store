package org.uvo.uvostore.pos;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.security.UvoHmac;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosCommandResponse;
import org.uvo.uvostore.support.PosSigning;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * F6. {@code PosClient.sendCatalogCommand} con sockets de verdad. La prueba end-to-end encontró que ningún comando de
 * catálogo salía: {@code HttpURLConnection} rechaza {@code PATCH} antes de conectar, y todas las pruebas de los
 * comandos simulaban {@code PosClient}. Aquí el método, la ruta v2, el cuerpo y la firma llegan a un servidor real.
 */
class PosCatalogCommandHttpTest {

    private static final String KEY_ID = "pos-77-tienda";
    private static final String SECRET = PosSigning.secret("comando-77");

    private final PosClient client = new PosClient(500, 2000, PosSigning.fixedOutbound(KEY_ID, SECRET));

    private HttpServer httpServer;
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicReference<String> requestPath = new AtomicReference<>();
    private final AtomicReference<Headers> headers = new AtomicReference<>();
    private final AtomicReference<byte[]> received = new AtomicReference<>();

    @AfterEach
    void stopServer() {
        if (httpServer != null) {
            httpServer.stop(0);
        }
    }

    @Test
    @DisplayName("Un PATCH llega al POS firmado, con contrato 2, la clave del comando y el cuerpo exacto")
    void aPatchCommandReachesThePos() throws IOException {
        startServer(200, "{\"success\":true,\"data\":{\"product_id\":1,\"version\":1002}}");
        String json = "{\"command_id\":\"c-1\",\"base_version\":1001,\"changes\":{\"price\":2600}}";

        PosCommandResponse response = client.sendCatalogCommand(connection(), "PATCH", "products/1", "c-1", json);

        assertThat(response.outcome()).isEqualTo(PosCommandResponse.Outcome.APPLIED);
        assertThat(response.data()).containsEntry("version", 1002);
        assertThat(method.get()).isEqualTo("PATCH");
        assertThat(requestPath.get()).isEqualTo("/api/v1/integraciones/ecommerce/products/1");
        assertThat(new String(received.get(), StandardCharsets.UTF_8)).isEqualTo(json);
        Headers sent = headers.get();
        assertThat(sent.getFirst("X-Uvo-Contract")).isEqualTo("2");
        assertThat(sent.getFirst("Idempotency-Key")).isEqualTo("c-1");
        assertThat(sent.getFirst("X-Uvo-Key-Id")).isEqualTo(KEY_ID);
        String canonical = UvoHmac.canonical("PATCH", requestPath.get(),
                Long.parseLong(sent.getFirst("X-Uvo-Timestamp")), sent.getFirst("X-Uvo-Nonce"), KEY_ID,
                json.getBytes(StandardCharsets.UTF_8));
        assertThat(UvoHmac.verify(SECRET, canonical, sent.getFirst("X-Uvo-Signature"))).isTrue();
    }

    @Test
    @DisplayName("Los POST de los comandos siguen saliendo, y un 409 VERSION_CONFLICT se clasifica como conflicto")
    void postCommandsAndConflicts() throws IOException {
        startServer(409, "{\"success\":false,\"error\":{\"code\":\"VERSION_CONFLICT\",\"message\":\"x\"}}");

        PosCommandResponse response = client.sendCatalogCommand(connection(), "POST", "products/1/discontinue", "c-2",
                "{\"command_id\":\"c-2\"}");

        assertThat(method.get()).isEqualTo("POST");
        assertThat(response.outcome()).isEqualTo(PosCommandResponse.Outcome.CONFLICT);
    }

    private void startServer(int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        httpServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        httpServer.createContext("/", exchange -> {
            method.set(exchange.getRequestMethod());
            requestPath.set(exchange.getRequestURI().getRawPath());
            headers.set(exchange.getRequestHeaders());
            received.set(exchange.getRequestBody().readAllBytes());
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        httpServer.start();
    }

    private PosConnection connection() {
        PosConnection connection = new PosConnection();
        connection.setApiUrl("http://localhost:" + httpServer.getAddress().getPort() + "/api/v1/");
        connection.setCompanyId(77L);
        connection.setContract((short) 2);
        return connection;
    }
}
