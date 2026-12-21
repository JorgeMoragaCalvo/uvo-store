package org.uvo.uvostore.pos;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.security.UvoHmac;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosDocumentFetch;
import org.uvo.uvostore.support.PosSigning;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * S12, contrato v2 §6.7. {@code PosClient.fetchSaleDocument} con sockets de verdad, como {@code PosCatalogReadTest}: la
 * ruta v2 y la firma con contrato 2, y cómo se clasifica cada respuesta. No lanza nunca.
 */
class PosDocumentFetchTest {

    private static final String KEY_ID = "pos-77-tienda";
    private static final String SECRET = PosSigning.secret("documento-77");
    private static final byte[] PDF = "%PDF-1.4\n%%EOF".getBytes(StandardCharsets.US_ASCII);

    private final PosClient client = new PosClient(500, 2000, PosSigning.fixedOutbound(KEY_ID, SECRET));

    private HttpServer httpServer;
    private final AtomicReference<String> requestPath = new AtomicReference<>();
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicReference<Headers> headers = new AtomicReference<>();

    @AfterEach
    void stopServer() {
        if (httpServer != null) {
            httpServer.stop(0);
        }
    }

    @Test
    @DisplayName("Pide la ruta v2 con la clave codificada, firmada con la llave tienda→POS y contrato 2")
    void fetchesThePdfSigned() throws IOException {
        startServer(200, "application/pdf", PDF, null);

        PosDocumentFetch fetch = client.fetchSaleDocument(connection(), "UVO-1001:77");

        assertThat(fetch.status()).isEqualTo(PosDocumentFetch.Status.OK);
        assertThat(fetch.pdf()).isEqualTo(PDF);
        assertThat(method.get()).isEqualTo("GET");
        assertThat(requestPath.get())
                .isEqualTo("/api/v1/integraciones/ecommerce/orders/external/UVO-1001%3A77/document");
        Headers sent = headers.get();
        assertThat(sent.getFirst("X-Uvo-Contract")).isEqualTo("2");
        assertThat(sent.getFirst("X-Company-ID")).isEqualTo("77");
        assertThat(sent.getFirst("X-Uvo-Key-Id")).isEqualTo(KEY_ID);
        assertThat(sent.getFirst("Accept")).isEqualTo("application/pdf");
        String canonical = UvoHmac.canonical("GET", requestPath.get(),
                Long.parseLong(sent.getFirst("X-Uvo-Timestamp")), sent.getFirst("X-Uvo-Nonce"), KEY_ID, new byte[0]);
        assertThat(UvoHmac.verify(SECRET, canonical, sent.getFirst("X-Uvo-Signature"))).isTrue();
    }

    @Test
    @DisplayName("409 DOCUMENT_NOT_ISSUED con su Retry-After, 404 NOT_PROCESSED, y un 200 que no es PDF")
    void contractErrors() throws IOException {
        startServer(409, "application/json", json("DOCUMENT_NOT_ISSUED"), "30");
        PosDocumentFetch notIssued = client.fetchSaleDocument(connection(), "UVO-1:77");
        assertThat(notIssued.status()).isEqualTo(PosDocumentFetch.Status.NOT_ISSUED);
        assertThat(notIssued.retryAfter()).isEqualTo(Duration.ofSeconds(30));
        stopServer();

        startServer(404, "application/json", json("NOT_PROCESSED"), null);
        assertThat(client.fetchSaleDocument(connection(), "UVO-1:77").status())
                .isEqualTo(PosDocumentFetch.Status.NOT_FOUND);
        stopServer();

        startServer(200, "text/html", "<html>proxy</html>".getBytes(StandardCharsets.UTF_8), null);
        assertThat(client.fetchSaleDocument(connection(), "UVO-1:77").status())
                .isEqualTo(PosDocumentFetch.Status.REJECTED);
    }

    @Test
    @DisplayName("Un 404 sin código y un 503 se reintentan; un 403 SCOPE_REQUIRED es un rechazo")
    void retryableAndRejected() throws IOException {
        startServer(404, "text/plain", new byte[0], null);
        assertThat(client.fetchSaleDocument(connection(), "UVO-1:77").status())
                .isEqualTo(PosDocumentFetch.Status.RETRYABLE);
        stopServer();

        startServer(503, "application/json", json("UNAVAILABLE"), null);
        assertThat(client.fetchSaleDocument(connection(), "UVO-1:77").status())
                .isEqualTo(PosDocumentFetch.Status.RETRYABLE);
        stopServer();

        startServer(403, "application/json", json("SCOPE_REQUIRED"), null);
        assertThat(client.fetchSaleDocument(connection(), "UVO-1:77").status())
                .isEqualTo(PosDocumentFetch.Status.REJECTED);
    }

    @Test
    @DisplayName("Sin nadie escuchando no lanza: se reintenta")
    void connectionRefusedIsRetryable() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        PosConnection connection = new PosConnection();
        connection.setApiUrl("http://localhost:" + port);
        connection.setCompanyId(77L);

        assertThat(client.fetchSaleDocument(connection, "UVO-1:77").status())
                .isEqualTo(PosDocumentFetch.Status.RETRYABLE);
    }

    private static byte[] json(String code) {
        return ("{\"success\":false,\"error\":{\"code\":\"" + code + "\",\"message\":\"x\",\"details\":{}}}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private void startServer(int status, String contentType, byte[] body, String retryAfter) throws IOException {
        httpServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        httpServer.createContext("/", exchange -> {
            requestPath.set(exchange.getRequestURI().getRawPath());
            method.set(exchange.getRequestMethod());
            headers.set(exchange.getRequestHeaders());
            exchange.getResponseHeaders().add("Content-Type", contentType);
            if (retryAfter != null) {
                exchange.getResponseHeaders().add("Retry-After", retryAfter);
            }
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            } else {
                exchange.close();
            }
        });
        httpServer.start();
    }

    private PosConnection connection() {
        PosConnection connection = new PosConnection();
        connection.setApiUrl("http://localhost:" + httpServer.getAddress().getPort() + "/api/v1/");
        connection.setCompanyId(77L);
        return connection;
    }
}
