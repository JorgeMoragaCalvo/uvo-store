package org.uvo.uvostore.service.pos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import org.uvo.uvostore.config.LogContext;
import org.uvo.uvostore.config.RecoveryModePolicy;
import org.uvo.uvostore.config.RequestIdFilter;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.security.UvoHmac;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Las llamadas de la tienda al POS (contrato UvoPOS ↔ uvo-store v1): registrar una venta (§7), consultarla (§9) y leer
 * el catálogo para conciliar (§5).
 *
 * <p>IMP-08. Cada petición va firmada con UVO-HMAC ({@link UvoHmac}) con la llave tienda→POS vigente de la conexión,
 * con un nonce nuevo, y lleva {@code X-Uvo-Contract: 1}. Se firma la ruta exacta que viaja y los bytes exactos del
 * cuerpo: por eso el cuerpo se manda como bytes y la URI ya armada, para que nada la vuelva a codificar.
 */
@Component
public class PosClient {

    private static final Logger log = LoggerFactory.getLogger(PosClient.class);

    /** S12. La base de las rutas v2 de AlfozAPI, después de {@code /api/v1/}. */
    static final String V2_SALES_PATH = "integraciones/ecommerce/orders/external";
    /** S12. Tope del PDF de un documento: una boleta de una página pesa decenas de KB. */
    static final int MAX_DOCUMENT_BYTES = 10 * 1024 * 1024;
    private static final Pattern TRAILING_API_VERSION = Pattern.compile("/api/v\\d+$");

    /** El formato de {@code X-Request-Id} que pide el contrato (§11). */
    private static final Pattern CONTRACT_REQUEST_ID = Pattern.compile("^[A-Za-z0-9-]{8,64}$");

    private static final String SALES_PATH = "orders/external";

    private final RestClient restClient;
    /**
     * F6. Solo para los comandos de catálogo: {@code HttpURLConnection} (el de {@link #restClient}) no admite
     * {@code PATCH} y fallaba con {@code ProtocolException: Invalid HTTP method: PATCH} antes de salir, así que ningún
     * cambio del panel llegaba al POS. Lo encontró la prueba end-to-end; las pruebas simulaban {@code PosClient}. Las
     * ventas siguen por el cliente de siempre, porque su clasificación de tiempos (§10) depende de sus excepciones.
     *
     * <p>Se crea con el primer comando y no al arrancar: {@code java.net.http.HttpClient} abre su selector (un hilo y,
     * en Windows, un socket local) al construirse, y una tienda con el POS apagado, que es lo de fábrica, nunca lo usa.
     */
    private volatile RestClient commandClient;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final RecoveryModePolicy recoveryMode;
    private final PosSigningKeys signingKeys;

    /** Para las pruebas: sin modo recuperación y con una llave fija. */
    public PosClient(int connectTimeoutMs, int readTimeoutMs, PosSigningKeys signingKeys) {
        this(connectTimeoutMs, readTimeoutMs, RecoveryModePolicy.inactive(), signingKeys);
    }

    @Autowired
    public PosClient(@Value("${app.pos.connect-timeout-ms:5000}") int connectTimeoutMs,
                     @Value("${app.pos.read-timeout-ms:20000}") int readTimeoutMs,
                     RecoveryModePolicy recoveryMode, PosSigningKeys signingKeys) {
        this.recoveryMode = recoveryMode;
        this.signingKeys = signingKeys;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.restClient = RestClient.builder()
                .requestFactory(clientRequestFactory(connectTimeoutMs, readTimeoutMs))
                .requestInterceptor((request, body, execution) -> {
                    // PROD-15b. El id con el que se sigue esta llamada en nuestros logs: el de la petición que
                    // encoló la venta (OutboxDispatcher lo pone desde la fila) o el de la pasada del job. El POS lo
                    // registra y lo devuelve, así una venta se sigue entre los dos sistemas con un solo id.
                    request.getHeaders().set(RequestIdFilter.HEADER, contractRequestId(LogContext.requestId()));
                    return execution.execute(request, body);
                })
                .build();
    }

    private RestClient commandClient() {
        RestClient client = commandClient;
        if (client == null) {
            synchronized (this) {
                client = commandClient;
                if (client == null) {
                    client = restClient.mutate()
                            .requestFactory(commandRequestFactory(connectTimeoutMs, readTimeoutMs))
                            .build();
                    commandClient = client;
                }
            }
        }
        return client;
    }

    /**
     * Registra una venta (§7). {@code json} son los bytes exactos que se firman y se mandan: la fila del outbox los
     * fija la primera vez, y cada reintento manda los mismos.
     *
     * <p>PROD-13b: no lanza. Devuelve qué pasó, clasificado como pide el §10: si la venta pudo haber llegado. Lo que
     * falla antes de llegar a la respuesta (conectar) sale como {@code ResourceAccessException}, y lo que falla al
     * leerla, dentro del exchange.
     */
    public PosDelivery notifyOrder(PosConnection connection, String idempotencyKey, String json) {
        // IMP-09. Lanza a propósito, en vez de devolver un PosDelivery: con el modo recuperación nadie debería llegar
        // aquí (el outbox no corre), y si alguien llega, la venta no puede salir con un resultado que parezca normal.
        // La consulta y la lectura del catálogo sí se permiten: no tienen efectos en el POS.
        recoveryMode.requireInactive("la venta al POS");
        Optional<PosSigningKeys.SigningKey> key = signingKeys.outboundFor(connection);
        if (key.isEmpty()) {
            return PosDelivery.notSent("La conexión no tiene una llave tienda→POS vigente");
        }
        // Contrato v2 (§7): la venta va por la base de la integración y firmada con contrato 2. AlfozAPI no escucha la
        // ruta v1 (/api/v1/orders/external): sin esto ninguna venta web de una conexión v2 llegaba al POS.
        URI uri = endpoint(connection, salesPath(connection));
        byte[] body = json.getBytes(StandardCharsets.UTF_8);

        try {
            return signed(restClient.post().uri(uri), "POST", uri, body, connection, key.get(), contractOf(connection),
                    MediaType.APPLICATION_JSON)
                    .header("Idempotency-Key", idempotencyKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchangeForRequiredValue((request, response) -> classify(response));
        } catch (ResponseLostException e) {
            return PosDelivery.uncertain("La petición salió y no llegó respuesta: " + describe(e.getCause()));
        } catch (ResourceAccessException e) {
            if (hasCause(e, ResponseLostException.class)) {
                return PosDelivery.uncertain("La petición salió y no llegó respuesta: " + describe(rootCause(e)));
            }
            return neverReachedThePos(e)
                    ? PosDelivery.notSent("No se pudo conectar con el POS: " + describe(rootCause(e)))
                    : PosDelivery.uncertain("Fallo de red durante el envío: " + describe(rootCause(e)));
        } catch (RuntimeException e) {
            return PosDelivery.uncertain("Error inesperado durante el envío: " + describe(e));
        }
    }

    /**
     * Consulta si el POS registró una venta (§9). Es una lectura sin efectos: se permite en modo recuperación y no
     * lanza. Cualquier respuesta que no sea una de las tres que define el contrato es {@link PosLookup.Status#UNKNOWN}:
     * un 404 sin {@code NOT_PROCESSED} (un proxy, una ruta que no existe) no significa nada.
     */
    public PosLookup lookup(PosConnection connection, String idempotencyKey) {
        Optional<PosSigningKeys.SigningKey> key = signingKeys.outboundFor(connection);
        if (key.isEmpty()) {
            return PosLookup.unknown("La conexión no tiene una llave tienda→POS vigente");
        }
        // La clave va codificada en la ruta (':' viaja como %3A) y se firma así, codificada.
        URI uri = endpoint(connection, salesPath(connection) + "/"
                + URLEncoder.encode(idempotencyKey, StandardCharsets.UTF_8));
        try {
            return signed(restClient.method(org.springframework.http.HttpMethod.GET).uri(uri), "GET", uri, new byte[0],
                    connection, key.get(), contractOf(connection), MediaType.APPLICATION_JSON)
                    .exchangeForRequiredValue((request, response) -> classifyLookup(response));
        } catch (RuntimeException e) {
            return PosLookup.unknown("No se pudo consultar la venta: " + describe(rootCause(e)));
        }
    }

    /**
     * POS-4. Lo que el POS tiene de estos productos (§5, {@link PosCatalogSnapshot}), para la conciliación. Hasta 200
     * por petición.
     *
     * <p>No clasifica los fallos como {@link #notifyOrder}: es una lectura, repetirla no tiene efectos, y la
     * conciliación solo necesita saber si tiene datos o no. Tampoco lanza: un POS caído no puede tumbar la pasada
     * de las demás empresas.
     */
    public PosCatalogSnapshot readCatalog(PosConnection connection, Collection<Long> externalIds) {
        Optional<PosSigningKeys.SigningKey> key = signingKeys.outboundFor(connection);
        if (key.isEmpty()) {
            return PosCatalogSnapshot.failed("La conexión no tiene una llave tienda→POS vigente");
        }
        try {
            // S9. Una conexión v2 lee por la base v2 con su contrato; la v1, por la ruta de siempre.
            boolean v2 = isV2(connection);
            URI uri = endpoint(connection, v2 ? V2_CATALOG_PATH + "products/snapshot" : "products/snapshot");
            byte[] body = ("{\"product_ids\":[" + externalIds.stream().map(String::valueOf)
                    .collect(Collectors.joining(",")) + "]}").getBytes(StandardCharsets.UTF_8);
            return signed(restClient.post().uri(uri), "POST", uri, body, connection, key.get(),
                    v2 ? UvoHmac.CONTRACT_V2 : UvoHmac.CONTRACT_VERSION, MediaType.APPLICATION_JSON)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchangeForRequiredValue((request, response) -> {
                        HttpStatusCode status = response.getStatusCode();
                        if (!status.is2xxSuccessful()) {
                            ErrorBody error = ErrorBody.of(readLeniently(response));
                            return PosCatalogSnapshot.failed("El POS respondió HTTP " + status.value()
                                    + error.suffix() + " a la lectura del catálogo");
                        }
                        Map<String, Object> parsed = readLeniently(response);
                        return parsed == null
                                ? PosCatalogSnapshot.failed("El POS respondió con un cuerpo ilegible")
                                : PosCatalogSnapshot.parse(parsed);
                    });
        } catch (RuntimeException e) {
            return PosCatalogSnapshot.failed("No se pudo leer el catálogo del POS: " + describe(rootCause(e)));
        }
    }

    /**
     * S12, contrato v2 §6.7. El PDF del documento de una venta: {@code GET {base}/orders/external/{clave}/document},
     * con {@code X-Uvo-Contract: 2} y el permiso {@code orders:read} de la llave tienda→POS. La base v2 es
     * {@code /api/v1/integraciones/ecommerce/}, distinta de la v1 de la venta.
     *
     * <p>Es una lectura: se permite en modo recuperación y no lanza. Un PDF de más de {@link #MAX_DOCUMENT_BYTES}, o
     * algo que no empieza como un PDF, es {@link PosDocumentFetch.Status#REJECTED}.
     */
    public PosDocumentFetch fetchSaleDocument(PosConnection connection, String idempotencyKey) {
        return fetchDocument(connection, V2_SALES_PATH + "/"
                + URLEncoder.encode(idempotencyKey, StandardCharsets.UTF_8) + "/document");
    }

    /**
     * Contrato v2 §9. El PDF de la nota de crédito de una reversa:
     * {@code GET {base}/orders/external/{venta}/reversal/{reversa}/document}, con las mismas reglas que
     * {@link #fetchSaleDocument}. AlfozAPI busca la reversa junto con su venta, en la empresa de la llave.
     */
    public PosDocumentFetch fetchCreditNoteDocument(PosConnection connection, String saleKey, String reversalKey) {
        return fetchDocument(connection, V2_SALES_PATH + "/" + URLEncoder.encode(saleKey, StandardCharsets.UTF_8)
                + "/reversal/" + URLEncoder.encode(reversalKey, StandardCharsets.UTF_8) + "/document");
    }

    /** F3, contrato v2 §11: lo que contestó AlfozAPI a la consulta del derecho de uso. */
    public record EntitlementFetch(int status, String body, String error) {
        public boolean ok() {
            return status == 200 && body != null;
        }
    }

    /** Tope del cuerpo de {@code /entitlement}: un JWS de un par de cientos de bytes. */
    static final int MAX_ENTITLEMENT_BYTES = 16 * 1024;

    /**
     * F3, contrato v2 §11. {@code GET {base}/integraciones/ecommerce/entitlement}, firmado con la llave tienda→POS
     * y {@code X-Uvo-Contract: 2}. Devuelve el cuerpo tal cual ({@code {"token": "…"}}); verificarlo es de
     * {@code StoreEntitlementService}. Nunca lanza: un fallo es un {@code error} y la tienda sigue con lo que tenía.
     */
    public EntitlementFetch fetchEntitlement(PosConnection connection) {
        Optional<PosSigningKeys.SigningKey> key = signingKeys.outboundFor(connection);
        if (key.isEmpty()) {
            return new EntitlementFetch(0, null, "La conexión no tiene una llave tienda→POS vigente");
        }
        URI uri = endpoint(connection, "integraciones/ecommerce/entitlement");
        try {
            return signed(restClient.method(org.springframework.http.HttpMethod.GET).uri(uri), "GET", uri, new byte[0],
                    connection, key.get(), UvoHmac.CONTRACT_V2, MediaType.APPLICATION_JSON)
                    .exchangeForRequiredValue((request, response) -> {
                        int status = response.getStatusCode().value();
                        byte[] bytes = response.getBody().readNBytes(MAX_ENTITLEMENT_BYTES + 1);
                        if (bytes.length > MAX_ENTITLEMENT_BYTES) {
                            return new EntitlementFetch(status, null, "Respuesta demasiado grande");
                        }
                        String body = new String(bytes, StandardCharsets.UTF_8);
                        return status == 200 ? new EntitlementFetch(status, body, null)
                                : new EntitlementFetch(status, null, "HTTP " + status);
                    });
        } catch (RuntimeException e) {
            return new EntitlementFetch(0, null, "No se pudo consultar el derecho de uso: " + describe(rootCause(e)));
        }
    }

    private PosDocumentFetch fetchDocument(PosConnection connection, String path) {
        Optional<PosSigningKeys.SigningKey> key = signingKeys.outboundFor(connection);
        if (key.isEmpty()) {
            return PosDocumentFetch.retryable("La conexión no tiene una llave tienda→POS vigente", null);
        }
        URI uri = endpoint(connection, path);
        try {
            return signed(restClient.method(org.springframework.http.HttpMethod.GET).uri(uri), "GET", uri, new byte[0],
                    connection, key.get(), UvoHmac.CONTRACT_V2, MediaType.APPLICATION_PDF)
                    .exchangeForRequiredValue((request, response) -> classifyDocument(response));
        } catch (RuntimeException e) {
            return PosDocumentFetch.retryable("No se pudo pedir el PDF: " + describe(rootCause(e)), null);
        }
    }

    /**
     * S7, contrato v2 §9. La reversa de una venta: {@code POST {base}/orders/external/{venta}/reversal}, con
     * {@code X-Uvo-Contract: 2}, el permiso {@code orders:write} e {@code Idempotency-Key} = {@code reversal_key}.
     *
     * <p>La v2 tiene idempotencia por clave (misma clave y mismo cuerpo dan 200 {@code duplicate}), así que una
     * respuesta perdida se puede reenviar con los mismos bytes: lo que la venta llama incierto, aquí se reintenta. La
     * clasificación es la de la venta (§10); un 404 {@code NOT_PROCESSED} (la venta no está en el POS) es
     * {@link PosDelivery.Outcome#NOT_SENT}, porque puede llegar.
     */
    public PosDelivery reverseSale(PosConnection connection, String saleKey, String reversalKey, String json) {
        recoveryMode.requireInactive("la reversa al POS");
        Optional<PosSigningKeys.SigningKey> key = signingKeys.outboundFor(connection);
        if (key.isEmpty()) {
            return PosDelivery.notSent("La conexión no tiene una llave tienda→POS vigente");
        }
        URI uri = endpoint(connection, V2_SALES_PATH + "/" + URLEncoder.encode(saleKey, StandardCharsets.UTF_8)
                + "/reversal");
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        try {
            return signed(restClient.post().uri(uri), "POST", uri, body, connection, key.get(), UvoHmac.CONTRACT_V2,
                    MediaType.APPLICATION_JSON)
                    .header("Idempotency-Key", reversalKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchangeForRequiredValue((request, response) -> classifyReversal(response));
        } catch (ResponseLostException e) {
            return PosDelivery.uncertain("La reversa salió y no llegó respuesta: " + describe(e.getCause()));
        } catch (ResourceAccessException e) {
            return neverReachedThePos(e) && !hasCause(e, ResponseLostException.class)
                    ? PosDelivery.notSent("No se pudo conectar con el POS: " + describe(rootCause(e)))
                    : PosDelivery.uncertain("Fallo de red durante la reversa: " + describe(rootCause(e)));
        } catch (RuntimeException e) {
            return PosDelivery.uncertain("Error inesperado durante la reversa: " + describe(e));
        }
    }

    /** F4. La base de los comandos de catálogo v2, después de {@code /api/v1/}. */
    static final String V2_CATALOG_PATH = "integraciones/ecommerce/";

    /** S9. Una conexión que habla el contrato 2 (V48 {@code contract}). */
    public static boolean isV2(PosConnection connection) {
        return connection.getContract() != null && connection.getContract() >= 2;
    }

    /** La ruta de la venta según el contrato de la conexión. */
    static String salesPath(PosConnection connection) {
        return isV2(connection) ? V2_SALES_PATH : SALES_PATH;
    }

    private static String contractOf(PosConnection connection) {
        return isV2(connection) ? UvoHmac.CONTRACT_V2 : UvoHmac.CONTRACT_VERSION;
    }

    /**
     * S9, contrato v2 §5.3. Una página de {@code products/changes} o {@code categories/changes} desde
     * {@code afterVersion}: {@code {data, next_after_version, has_more}}, o null si la lectura falló. No lanza.
     */
    public Map<String, Object> readChanges(PosConnection connection, String what, long afterVersion, int limit) {
        Optional<PosSigningKeys.SigningKey> key = signingKeys.outboundFor(connection);
        if (key.isEmpty()) {
            return null;
        }
        try {
            URI uri = endpoint(connection, V2_CATALOG_PATH + what + "/changes");
            byte[] body = ("{\"after_version\":" + afterVersion + ",\"limit\":" + limit + "}")
                    .getBytes(StandardCharsets.UTF_8);
            return signed(restClient.post().uri(uri), "POST", uri, body, connection, key.get(), UvoHmac.CONTRACT_V2,
                    MediaType.APPLICATION_JSON)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchangeForRequiredValue((request, response) -> response.getStatusCode().is2xxSuccessful()
                            ? readLeniently(response) : null);
        } catch (RuntimeException e) {
            log.warn("No se pudieron leer los cambios de {} del POS: {}", what, describe(rootCause(e)));
            return null;
        }
    }

    /**
     * S9, contrato v2 §6.6.1. Qué pasó con un comando cuya respuesta no llegó: {@code GET commands/{id}}. Devuelve
     * {@code data} ({@code status} APPLIED o REJECTED, con {@code response} o {@code error}); un mapa con
     * {@code status = NOT_PROCESSED} si el POS no lo recibió; o null si no se pudo saber. No lanza.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> queryCommand(PosConnection connection, String commandId) {
        Optional<PosSigningKeys.SigningKey> key = signingKeys.outboundFor(connection);
        if (key.isEmpty()) {
            return null;
        }
        try {
            URI uri = endpoint(connection, V2_CATALOG_PATH + "commands/" + commandId);
            return signed(restClient.method(org.springframework.http.HttpMethod.GET).uri(uri), "GET", uri, new byte[0],
                    connection, key.get(),
                    UvoHmac.CONTRACT_V2, MediaType.APPLICATION_JSON)
                    .exchangeForRequiredValue((request, response) -> {
                        Map<String, Object> body = readLeniently(response);
                        int status = response.getStatusCode().value();
                        if (status == 404) {
                            ErrorBody error = ErrorBody.of(body);
                            return "NOT_PROCESSED".equals(error.code()) ? Map.of("status", "NOT_PROCESSED") : null;
                        }
                        if (!response.getStatusCode().is2xxSuccessful() || body == null) {
                            return null;
                        }
                        return body.get("data") instanceof Map<?, ?> data ? (Map<String, Object>) data : body;
                    });
        } catch (RuntimeException e) {
            log.warn("No se pudo consultar el comando {} en el POS: {}", commandId, describe(rootCause(e)));
            return null;
        }
    }

    /**
     * F4 (S2), contrato v2 §6. Un comando de catálogo: {@code method} sobre {@code path} (relativo a la base v2, p. ej.
     * {@code products/17}), con {@code X-Uvo-Contract: 2}, la llave tienda→POS e {@code Idempotency-Key} =
     * {@code command_id}. {@code json} son los bytes exactos: cada reintento manda los mismos.
     *
     * <p>No lanza. Lo que no se sabe si llegó es {@link PosCommandResponse.Outcome#RETRY}: AlfozAPI guarda cada
     * {@code command_id}, así que un reenvío responde lo mismo sin aplicarlo dos veces.
     */
    public PosCommandResponse sendCatalogCommand(PosConnection connection, String method, String path, String commandId,
                                                 String json) {
        recoveryMode.requireInactive("los comandos de catálogo al POS");
        Optional<PosSigningKeys.SigningKey> key = signingKeys.outboundFor(connection);
        if (key.isEmpty()) {
            return PosCommandResponse.retry("La conexión no tiene una llave tienda→POS vigente");
        }
        URI uri = endpoint(connection, V2_CATALOG_PATH + path);
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        try {
            return signed(commandClient().method(org.springframework.http.HttpMethod.valueOf(method)).uri(uri), method, uri,
                    body, connection, key.get(), UvoHmac.CONTRACT_V2, MediaType.APPLICATION_JSON)
                    .header("Idempotency-Key", commandId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchangeForRequiredValue((request, response) -> classifyCommand(response));
        } catch (RuntimeException e) {
            return PosCommandResponse.retry("Sin respuesta del POS: " + describe(rootCause(e)));
        }
    }

    @SuppressWarnings("unchecked")
    private static PosCommandResponse classifyCommand(ConvertibleClientHttpResponse response) throws IOException {
        int code = response.getStatusCode().value();
        Map<String, Object> body = readLeniently(response);
        Duration retryAfter = retryAfter(response);
        if (response.getStatusCode().is2xxSuccessful()) {
            Map<String, Object> data = body != null && body.get("data") instanceof Map<?, ?> d
                    ? (Map<String, Object>) d : body;
            return new PosCommandResponse(PosCommandResponse.Outcome.APPLIED, code, null, null, data, null, null);
        }
        Map<String, Object> error = body != null && body.get("error") instanceof Map<?, ?> e ? (Map<String, Object>) e : Map.of();
        String errorCode = error.get("code") instanceof String c ? c : null;
        String message = error.get("message") instanceof String m ? m : null;
        Map<String, Object> details = error.get("details") instanceof Map<?, ?> d ? (Map<String, Object>) d : Map.of();
        PosCommandResponse.Outcome outcome;
        if (code == 409 && "VERSION_CONFLICT".equals(errorCode)) {
            outcome = PosCommandResponse.Outcome.CONFLICT;
        } else if (code == 408 || code == 429 || code >= 500
                || (code == 409 && ("IN_PROGRESS".equals(errorCode) || "CONNECTION_PAUSED".equals(errorCode)))
                // Un 404 sin código no es del contrato: AlfozAPI se esconde así, o la ruta aún no está desplegada.
                || (code == 404 && errorCode == null)) {
            outcome = PosCommandResponse.Outcome.RETRY;
        } else {
            outcome = PosCommandResponse.Outcome.REJECTED;
        }
        return new PosCommandResponse(outcome, code, errorCode, message, null, details, retryAfter);
    }

    private static PosDelivery classifyReversal(ConvertibleClientHttpResponse response) {
        HttpStatusCode status;
        try {
            status = response.getStatusCode();
        } catch (IOException e) {
            throw new ResponseLostException(e);
        }
        if (status.value() == 404) {
            ErrorBody error = ErrorBody.of(readLeniently(response));
            return "NOT_PROCESSED".equals(error.code())
                    ? PosDelivery.notSent("HTTP 404 NOT_PROCESSED: la venta todavía no está en el POS", error.code(),
                    retryAfter(response))
                    // Sin código no es del contrato: AlfozAPI se esconde así, o la ruta aún no está desplegada.
                    : PosDelivery.notSent("HTTP 404" + error.suffix() + " a la reversa", error.code(), retryAfter(response));
        }
        return classify(response);
    }

    private static PosDocumentFetch classifyDocument(ConvertibleClientHttpResponse response) throws IOException {
        int code = response.getStatusCode().value();
        if (code == 200) {
            byte[] bytes = response.getBody().readNBytes(MAX_DOCUMENT_BYTES + 1);
            if (bytes.length > MAX_DOCUMENT_BYTES) {
                return PosDocumentFetch.of(PosDocumentFetch.Status.REJECTED,
                        "El PDF supera " + (MAX_DOCUMENT_BYTES / (1024 * 1024)) + " MB");
            }
            if (!isPdf(bytes)) {
                return PosDocumentFetch.of(PosDocumentFetch.Status.REJECTED, "El POS respondió algo que no es un PDF");
            }
            return PosDocumentFetch.ok(bytes);
        }
        ErrorBody error = ErrorBody.of(readLeniently(response));
        String detail = "El POS respondió HTTP " + code + error.suffix() + " al pedir el PDF";
        if (code == 409 && "DOCUMENT_NOT_ISSUED".equals(error.code())) {
            return new PosDocumentFetch(PosDocumentFetch.Status.NOT_ISSUED, null, detail, retryAfter(response));
        }
        if (code == 404 && "NOT_PROCESSED".equals(error.code())) {
            return PosDocumentFetch.of(PosDocumentFetch.Status.NOT_FOUND, detail);
        }
        // Un 404 sin código no es del contrato: AlfozAPI se esconde así ante una IP que no admite, o la ruta aún no
        // está desplegada. Se reintenta hasta rendirse; reintentar una lectura no duplica nada.
        if (code == 404 || code == 408 || code == 429 || code >= 500) {
            return PosDocumentFetch.retryable(detail, retryAfter(response));
        }
        return PosDocumentFetch.of(PosDocumentFetch.Status.REJECTED, detail);
    }

    static boolean isPdf(byte[] bytes) {
        return bytes.length >= 5 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F'
                && bytes[4] == '-';
    }

    /** Las cabeceras de la firma (§3), con un nonce y un timestamp nuevos en cada petición. */
    private static <S extends RestClient.RequestHeadersSpec<S>> S signed(S spec, String method, URI uri, byte[] body,
                                                                         PosConnection connection,
                                                                         PosSigningKeys.SigningKey key) {
        return signed(spec, method, uri, body, connection, key, UvoHmac.CONTRACT_VERSION, MediaType.APPLICATION_JSON);
    }

    private static <S extends RestClient.RequestHeadersSpec<S>> S signed(S spec, String method, URI uri, byte[] body,
                                                                         PosConnection connection,
                                                                         PosSigningKeys.SigningKey key,
                                                                         String contract, MediaType accept) {
        long timestamp = System.currentTimeMillis() / 1000;
        String nonce = UvoHmac.newNonce();
        String canonical = UvoHmac.canonical(method, uri.getRawPath(), timestamp, nonce, key.keyId(), body);
        return spec
                .header(UvoHmac.HEADER_KEY_ID, key.keyId())
                .header(UvoHmac.HEADER_TIMESTAMP, Long.toString(timestamp))
                .header(UvoHmac.HEADER_NONCE, nonce)
                .header(UvoHmac.HEADER_SIGNATURE, UvoHmac.sign(key.secret(), canonical))
                .header(UvoHmac.HEADER_COMPANY, String.valueOf(connection.getCompanyId()))
                .header(UvoHmac.HEADER_CONTRACT, contract)
                .header("User-Agent", "UvoStore/1.0")
                .accept(accept);
    }

    /** §10, la tabla de la venta. */
    private static PosDelivery classify(ConvertibleClientHttpResponse response) {
        HttpStatusCode status;
        try {
            // Aquí se lee la línea de estado. Un timeout en este punto significa que la petición ya salió
            // entera: el POS pudo haberla procesado.
            status = response.getStatusCode();
        } catch (IOException e) {
            throw new ResponseLostException(e);
        }

        int code = status.value();
        if (status.is2xxSuccessful()) {
            // 201 registrada, 200 la misma venta repetida (§8). Un cuerpo ilegible no cambia eso: solo se pierde la
            // comparación de stock, que es una observación y no la entrega.
            return PosDelivery.sent(readLeniently(response));
        }
        ErrorBody error = ErrorBody.of(readLeniently(response));
        Duration retryAfter = retryAfter(response);
        if (code == 409 && "IN_PROGRESS".equals(error.code())) {
            // La misma clave se está procesando ahora: no se registró nada nuevo con esta petición.
            return PosDelivery.notSent("HTTP 409 IN_PROGRESS: el POS está procesando esta venta", error.code(), retryAfter);
        }
        if (code == 408 || code == 429) {
            // El POS dice explícitamente que no la procesó (se cansó de esperar el cuerpo, o pide calma).
            return PosDelivery.notSent("HTTP " + code + error.suffix() + ": el POS no procesó la petición",
                    error.code(), retryAfter);
        }
        if (code == 409 && "IDEMPOTENCY_CONFLICT".equals(error.code())) {
            return PosDelivery.rejected("HTTP 409" + error.suffix(), error.code());
        }
        if (code == 409) {
            // Un 409 sin un código conocido no dice si la venta entró.
            return PosDelivery.uncertain("HTTP 409" + error.suffix() + ": respuesta sin un código del contrato");
        }
        if (status.is4xxClientError()) {
            // 400, 401, 403, 422 (OUT_OF_STOCK, VALIDATION): el POS no registró nada y repetirla igual no sirve.
            return PosDelivery.rejected("HTTP " + code + error.suffix(), error.code());
        }
        return PosDelivery.uncertain("HTTP " + code + error.suffix() + ": el POS falló procesando la venta");
    }

    /** §9. */
    private static PosLookup classifyLookup(ConvertibleClientHttpResponse response) {
        HttpStatusCode status;
        try {
            status = response.getStatusCode();
        } catch (IOException e) {
            return PosLookup.unknown("Sin respuesta a la consulta: " + describe(e));
        }
        Map<String, Object> body = readLeniently(response);
        int code = status.value();
        // {"success": true, "data": {"status": "REGISTERED", "sale_id", "body_sha256", ...}} (ejemplo consulta.200).
        Map<?, ?> data = body != null && body.get("data") instanceof Map<?, ?> fields ? fields : body;
        if (code == 200 && data != null && "REGISTERED".equals(data.get("status"))) {
            return new PosLookup(PosLookup.Status.REGISTERED, asLong(data.get("sale_id")),
                    data.get("body_sha256") instanceof String hash ? hash : null, null, "REGISTERED");
        }
        ErrorBody error = ErrorBody.of(body);
        if (code == 404 && "NOT_PROCESSED".equals(error.code())) {
            return new PosLookup(PosLookup.Status.NOT_PROCESSED, null, null, null, "NOT_PROCESSED");
        }
        if (code == 409 && "IN_PROGRESS".equals(error.code())) {
            return new PosLookup(PosLookup.Status.IN_PROGRESS, null, null, retryAfter(response), "IN_PROGRESS");
        }
        return PosLookup.unknown("La consulta respondió HTTP " + code + error.suffix());
    }

    /** {@code {"success": false, "error": {"code", "message"}}} (§11). */
    private record ErrorBody(String code, String message) {

        @SuppressWarnings("unchecked")
        static ErrorBody of(Map<String, Object> body) {
            if (body != null && body.get("error") instanceof Map<?, ?> error) {
                Map<String, Object> fields = (Map<String, Object>) error;
                return new ErrorBody(fields.get("code") instanceof String c ? c : null,
                        fields.get("message") instanceof String m ? m : null);
            }
            return new ErrorBody(null, null);
        }

        /** " OUT_OF_STOCK: texto" para el detalle que ve una persona en «Envíos fallidos». */
        String suffix() {
            if (code == null && message == null) {
                return "";
            }
            String text = message == null ? "" : ": " + truncate(message);
            return " " + (code == null ? "" : code) + text;
        }

        private static String truncate(String text) {
            return text.length() > 300 ? text.substring(0, 300) + "…" : text;
        }
    }

    private static Duration retryAfter(ConvertibleClientHttpResponse response) {
        String value = response.getHeaders().getFirst("Retry-After");
        if (value == null) {
            return null;
        }
        try {
            long seconds = Long.parseLong(value.trim());
            return seconds >= 0 ? Duration.ofSeconds(Math.min(seconds, 3600)) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // Un cuerpo ilegible es null: quien llama decide qué significa.
    @SuppressWarnings("unchecked")
    private static Map<String, Object> readLeniently(ConvertibleClientHttpResponse response) {
        try {
            return response.bodyTo(Map.class);
        } catch (RuntimeException e) {
            log.warn("El POS respondió con un cuerpo ilegible: {}", e.getMessage());
            return null;
        }
    }

    private static Long asLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    /**
     * El {@code X-Request-Id} que sale. El contrato pide {@code [A-Za-z0-9-]{8,64}} y {@code RequestIdFilter} admite
     * además {@code .} y {@code _}: se cambian por {@code -}, así el id sigue reconociéndose en nuestros logs.
     */
    static String contractRequestId(String requestId) {
        if (requestId != null) {
            String candidate = requestId.replace('.', '-').replace('_', '-');
            if (CONTRACT_REQUEST_ID.matcher(candidate).matches()) {
                return candidate;
            }
        }
        return UUID.randomUUID().toString();
    }

    /**
     * La petición no llegó a salir: no hubo conexión. El timeout de conexión entra aquí —es lo más común con un host
     * caído— y se distingue del de lectura por el mensaje del JDK ("Connect timed out" frente a "Read timed out").
     */
    private static boolean neverReachedThePos(Throwable e) {
        Throwable root = rootCause(e);
        if (root instanceof ConnectException || root instanceof UnknownHostException
                || root instanceof NoRouteToHostException) {
            return true;
        }
        return root instanceof SocketTimeoutException
                && root.getMessage() != null
                && root.getMessage().toLowerCase(Locale.ROOT).contains("connect");
    }

    private static boolean hasCause(Throwable e, Class<? extends Throwable> type) {
        for (Throwable current = e; current != null; current = current.getCause()) {
            if (type.isInstance(current)) {
                return true;
            }
        }
        return false;
    }

    private static Throwable rootCause(Throwable e) {
        Throwable current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    private static String describe(Throwable e) {
        return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
    }

    // La URL base de la conexión sin una /api/vN final, más /api/v1/<endpoint>. Si la base tiene una ruta propia
    // (https://pos.ejemplo.cl/alfoz), esa ruta viaja y se firma también: se firma getRawPath de esta URI.
    private static URI endpoint(PosConnection connection, String endpoint) {
        String apiUrl = connection.getApiUrl();
        String trimmed = apiUrl.endsWith("/") ? apiUrl.substring(0, apiUrl.length() - 1) : apiUrl;
        String baseUrl = TRAILING_API_VERSION.matcher(trimmed).replaceAll("");
        return URI.create(baseUrl + "/api/v1/" + endpoint);
    }

    // R1: el tope de lectura (20 s, §11) es configurable: si el POS resulta ser legítimamente más lento, se sube la
    // propiedad (y con ella el plazo de apagado, ver application.properties).
    private static org.springframework.http.client.ClientHttpRequestFactory clientRequestFactory(
            int connectTimeoutMs, int readTimeoutMs) {
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        return factory;
    }

    /** F6. {@code java.net.http} admite {@code PATCH}. HTTP/1.1 fijo: sin intento de pasar a h2c contra el POS. */
    private static org.springframework.http.client.ClientHttpRequestFactory commandRequestFactory(
            int connectTimeoutMs, int readTimeoutMs) {
        java.net.http.HttpClient http = java.net.http.HttpClient.newBuilder()
                .version(java.net.http.HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
                .build();
        var factory = new org.springframework.http.client.JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return factory;
    }

    /** La respuesta se perdió después de enviar la petición entera. Solo existe para salir del exchange. */
    private static final class ResponseLostException extends RuntimeException {
        ResponseLostException(IOException cause) {
            super(cause);
        }
    }
}
