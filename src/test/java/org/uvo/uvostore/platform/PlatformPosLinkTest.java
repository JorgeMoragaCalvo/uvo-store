package org.uvo.uvostore.platform;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.web.servlet.RequestBuilder;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.PosConnectionKey;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.PosConnectionKeyRepository;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.security.UvoHmac;
import org.uvo.uvostore.service.pos.PosConnectionKeyService;
import org.uvo.uvostore.support.AuditRows;
import org.uvo.uvostore.support.IntegrationTestSupport;
import org.uvo.uvostore.support.PosSigning;
import org.uvo.uvostore.support.WithPosIntegration;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato v2 §3.3, del lado tienda: AlfozAPI entrega el estado de la conexión, instala la llave nueva de una rotación y
 * revoca llaves por la API de plataforma. Las tres son idempotentes porque AlfozAPI reintenta hasta recibir un 2xx.
 */
@WithPosIntegration
@DisplayName("Plataforma: estado y llaves de la conexión con UvoPOS (contrato v2 §3.3)")
class PlatformPosLinkTest extends IntegrationTestSupport {

    @Value("${app.platform-api-key}")
    private String platformKey;

    @Autowired
    private PosConnectionRepository connectionRepository;
    @Autowired
    private PosConnectionKeyRepository keyRepository;
    @PersistenceContext
    private EntityManager entityManager;

    private long companyId;
    private long storeId;
    private String outboundKeyId;
    private String inboundKeyId;
    private String inboundSecret;

    @BeforeEach
    void onboard() throws Exception {
        long seq = nextSeq();
        companyId = 890_000_000L + seq;
        outboundKeyId = "ec" + companyId + "-in-aaaa";
        inboundKeyId = "ec" + companyId + "-out-bbbb";
        inboundSecret = PosSigning.secret("in-" + companyId);
        String body = """
                {"slug":"v2-%d","domain":"","storeName":"Tienda v2","adminName":"Dueño","adminEmail":"v2-%d@test.local",
                 "pos":{"companyId":%d,"companyName":"Empresa v2","apiUrl":"https://api.uvo.test",
                        "outboundKeyId":"%s","outboundSecret":"%s","inboundKeyId":"%s","inboundSecret":"%s",
                        "scopes":["orders:write","catalog:read","orders:write"],"contract":2,"state":"VINCULANDO"}}"""
                .formatted(seq, seq, companyId, outboundKeyId, PosSigning.secret("out-" + companyId), inboundKeyId,
                        inboundSecret);
        String response = mockMvc.perform(platform(post("/api/platform/stores").contentType("application/json").content(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        storeId = objectMapper.readTree(response).get("storeId").asLong();
    }

    private RequestBuilder platform(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder) {
        return builder.header("X-Platform-Key", platformKey).header("X-Platform-Operator", "alfozapi");
    }

    private RequestBuilder putState(long seq, String state, String extra) {
        return platform(put("/api/platform/stores/" + storeId + "/pos-connection")
                .contentType("application/json")
                .content("{\"seq\":" + seq + ",\"state\":\"" + state + "\"" + extra + "}"));
    }

    private RequestBuilder installKey(String direction, String keyId, String secret, String previous, String expires) {
        String body = "{\"direction\":\"" + direction + "\",\"key_id\":\"" + keyId + "\",\"secret\":\"" + secret + "\""
                + (previous == null ? "" : ",\"previous_key_id\":\"" + previous + "\"")
                + (expires == null ? "" : ",\"previous_expires_at\":\"" + expires + "\"") + "}";
        return platform(post("/api/platform/stores/" + storeId + "/pos-keys").contentType("application/json").content(body));
    }

    private RequestBuilder revoke(String keyId) {
        return platform(post("/api/platform/stores/" + storeId + "/pos-keys/" + keyId + "/revoke"));
    }

    private PosConnection connection() {
        entityManager.flush();
        entityManager.clear();
        return connectionRepository.findByCompanyId(companyId).orElseThrow();
    }

    private PosConnectionKey key(PosConnectionKey.Direction direction, String keyId) {
        entityManager.flush();
        entityManager.clear();
        return keyRepository.findWithConnection(direction, keyId).orElseThrow();
    }

    private List<AuditRows.Row> audit(String action) {
        entityManager.flush();
        Store store = storeRepository.findById(storeId).orElseThrow();
        return auditRows(store, action);
    }

    /** Un {@code /api/sync/product} firmado con la llave POS→tienda que se indique. */
    private RequestBuilder sync(String keyId, String secret) {
        long external = nextSeq();
        return PosSigning.signedPost("/api/sync/product", """
                        {"companyId":%d,"externalId":%d,"sku":"V2-%d","name":"Cafe","version":1,"price":8990,"stock":3,
                         "categoryName":"Café"}""".formatted(companyId, external, external),
                String.valueOf(companyId), keyId, secret, System.currentTimeMillis() / 1000, UvoHmac.newNonce());
    }

    @Test
    @DisplayName("el alta guarda el estado, el contrato y los permisos (ordenados y sin repetir), con seq 0")
    void altaGuardaElEstado() {
        PosConnection c = connection();
        assertThat(c.getLinkState()).isEqualTo(PosLinkState.VINCULANDO);
        assertThat(c.getContract()).isEqualTo((short) 2);
        assertThat(c.getScopes()).isEqualTo("catalog:read,orders:write");
        assertThat(c.getStateSeq()).isZero();
        assertThat(c.getStateChangedAt()).isNotNull();
    }

    @Test
    @DisplayName("un alta no puede nacer revocada ni con un permiso mal formado")
    void altaValida() throws Exception {
        long other = 891_000_000L + nextSeq();
        String body = """
                {"slug":"v2x-%d","domain":"","storeName":"T","adminName":"D","adminEmail":"v2x-%d@test.local",
                 "pos":{"companyId":%d,"companyName":"E","apiUrl":"https://api.uvo.test",
                        "outboundKeyId":"o-%d","outboundSecret":"%s","inboundKeyId":"i-%d","inboundSecret":"%s",
                        "state":"%s","scopes":[%s]}}""";
        mockMvc.perform(platform(post("/api/platform/stores").contentType("application/json").content(body.formatted(
                        other, other, other, other, PosSigning.secret("o" + other), other, PosSigning.secret("i" + other),
                        "REVOCADA", "\"catalog:read\""))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(platform(post("/api/platform/stores").contentType("application/json").content(body.formatted(
                        other, other, other, other, PosSigning.secret("o" + other), other, PosSigning.secret("i" + other),
                        "VINCULANDO", "\"Catalog Read\""))))
                .andExpect(status().isBadRequest());
        assertThat(connectionRepository.findByCompanyId(other)).isEmpty();
    }

    @Test
    @DisplayName("PUT estado: se aplica un seq mayor, se ignora uno igual o menor, y solo lo aplicado deja auditoría")
    void estadoConSeq() throws Exception {
        mockMvc.perform(putState(2, "ACTIVA", ",\"contract\":2,\"scopes\":[\"catalog:read\"],\"changed_at\":\"2026-12-15T10:20:00-03:00\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.state").value("ACTIVA"))
                .andExpect(jsonPath("$.seq").value(2))
                .andExpect(jsonPath("$.scopes[0]").value("catalog:read"))
                .andExpect(jsonPath("$.active").value(true));
        PosConnection c = connection();
        assertThat(c.getLinkState()).isEqualTo(PosLinkState.ACTIVA);
        assertThat(c.getStateChangedAt()).isEqualTo(Instant.parse("2026-12-15T13:20:00Z"));

        mockMvc.perform(putState(2, "PAUSADA", "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false)).andExpect(jsonPath("$.state").value("ACTIVA"));
        mockMvc.perform(putState(1, "PAUSADA", "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false));

        List<AuditRows.Row> rows = audit("POS_CONNECTION_UPDATE");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).actorType()).isEqualTo("PLATFORM");
        assertThat(rows.get(0).actorLabel()).isEqualTo("alfozapi");
        JsonNode details = rows.get(0).json();
        assertThat(details.toString()).contains("VINCULANDO").contains("ACTIVA");
    }

    @Test
    @DisplayName("PAUSADA solo se registra: la conexión sigue activa para que las ventas esperen en el outbox")
    void pausada() throws Exception {
        mockMvc.perform(putState(3, "PAUSADA", "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));
        assertThat(connection().isActive()).isTrue();
    }

    @Test
    @DisplayName("REVOCADA revoca las llaves y desactiva la conexión; después no admite otro estado ni llaves")
    void revocada() throws Exception {
        mockMvc.perform(sync(inboundKeyId, inboundSecret)).andExpect(status().isOk());

        mockMvc.perform(putState(5, "REVOCADA", "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        assertThat(connection().isActive()).isFalse();
        assertThat(key(PosConnectionKey.Direction.INBOUND, inboundKeyId).getRevokedAt()).isNotNull();
        assertThat(key(PosConnectionKey.Direction.OUTBOUND, outboundKeyId).getRevokedAt()).isNotNull();
        mockMvc.perform(sync(inboundKeyId, inboundSecret)).andExpect(status().isUnauthorized());

        mockMvc.perform(putState(6, "ACTIVA", "")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("revocada")));
        mockMvc.perform(putState(7, "REVOCADA", "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true));
        mockMvc.perform(installKey("INBOUND", "nueva-" + companyId, PosSigning.secret("n" + companyId), null, null))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PUT estado valida seq, estado, contrato y permisos")
    void estadoValida() throws Exception {
        mockMvc.perform(putState(0, "ACTIVA", "")).andExpect(status().isBadRequest());
        mockMvc.perform(putState(2, "PROVISIONANDO", "")).andExpect(status().isBadRequest());
        mockMvc.perform(putState(2, "ACTIVA", ",\"contract\":3")).andExpect(status().isBadRequest());
        mockMvc.perform(putState(2, "ACTIVA", ",\"scopes\":[\"Catalog Read\"]")).andExpect(status().isBadRequest());
        assertThat(connection().getStateSeq()).isZero();
    }

    @Test
    @DisplayName("instalar la POS→tienda: las dos firman durante la gracia, la anterior se retira cuando dice AlfozAPI")
    void instalarEntrada() throws Exception {
        String nuevaId = "ec" + companyId + "-out-cccc";
        String nueva = PosSigning.secret("nueva-in-" + companyId);
        Instant expira = Instant.now().plus(Duration.ofDays(3));
        String expiraTexto = OffsetDateTime.ofInstant(expira, ZoneOffset.ofHours(-3)).toString();

        String response = mockMvc.perform(installKey("INBOUND", nuevaId, nueva, inboundKeyId, expiraTexto))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.direction").value("INBOUND"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain(nueva);

        mockMvc.perform(sync(nuevaId, nueva)).andExpect(status().isOk());
        // La anterior sigue en su gracia.
        mockMvc.perform(sync(inboundKeyId, inboundSecret)).andExpect(status().isOk());
        Instant retiro = key(PosConnectionKey.Direction.INBOUND, inboundKeyId).getRetiresAt();
        assertThat(Duration.between(expira, retiro).abs()).isLessThan(Duration.ofSeconds(2));

        mockMvc.perform(installKey("INBOUND", nuevaId, nueva, inboundKeyId, expiraTexto))
                .andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(false));
        List<AuditRows.Row> rows = audit("POS_KEY_INSTALL");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).details()).contains(nuevaId).doesNotContain(nueva);
    }

    @Test
    @DisplayName("instalar la tienda→POS: la tienda firma con la nueva desde ya; sin fecha, la anterior vive 7 días")
    void instalarSalida(@Autowired PosConnectionKeyService keyService) throws Exception {
        String nuevaId = "ec" + companyId + "-in-dddd";
        mockMvc.perform(installKey("OUTBOUND", nuevaId, PosSigning.secret("nueva-out-" + companyId), outboundKeyId, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(true));

        assertThat(keyService.currentOutbound(connection()).orElseThrow().getKeyId()).isEqualTo(nuevaId);
        Instant retiro = key(PosConnectionKey.Direction.OUTBOUND, outboundKeyId).getRetiresAt();
        assertThat(Duration.between(Instant.now().plus(Duration.ofDays(7)), retiro).abs()).isLessThan(Duration.ofMinutes(1));
    }

    @Test
    @DisplayName("instalar rechaza una anterior ajena, un secreto corto y un key_id ya usado")
    void instalarValida() throws Exception {
        mockMvc.perform(installKey("INBOUND", "x-" + companyId, PosSigning.secret("x" + companyId), "no-existe", null))
                .andExpect(status().isBadRequest());
        mockMvc.perform(installKey("INBOUND", "x-" + companyId, "corto", null, null))
                .andExpect(status().isBadRequest());
        // Mismo key_id con otro secreto.
        mockMvc.perform(installKey("OUTBOUND", outboundKeyId, PosSigning.secret("z" + companyId), null, null))
                .andExpect(status().isBadRequest());
        // La anterior es de la otra dirección.
        mockMvc.perform(installKey("INBOUND", "w-" + companyId, PosSigning.secret("w" + companyId), outboundKeyId, null))
                .andExpect(status().isBadRequest());
        assertThat(keyRepository.findWithConnection(PosConnectionKey.Direction.INBOUND, "x-" + companyId)).isEmpty();
    }

    @Test
    @DisplayName("revocar: en el acto, repetido no cambia nada, una llave ajena es 404; sin llave vigente la conexión se apaga")
    void revocar() throws Exception {
        mockMvc.perform(revoke(inboundKeyId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.direction").value("INBOUND"))
                .andExpect(jsonPath("$.active").value(false));
        mockMvc.perform(sync(inboundKeyId, inboundSecret)).andExpect(status().isUnauthorized());
        mockMvc.perform(revoke(inboundKeyId)).andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(false));
        mockMvc.perform(revoke("no-es-de-nadie")).andExpect(status().isNotFound());
        assertThat(audit("POS_KEY_REVOKE")).hasSize(1);

        mockMvc.perform(installKey("INBOUND", "ec" + companyId + "-out-eeee", PosSigning.secret("e" + companyId), null, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
    }

    @Test
    @DisplayName("sin conexión o sin tienda es 404; sin la llave de plataforma, 401")
    void accesos() throws Exception {
        Store sinPos = createStore("sinpos-" + nextSeq());
        mockMvc.perform(platform(put("/api/platform/stores/" + sinPos.getId() + "/pos-connection")
                        .contentType("application/json").content("{\"seq\":1,\"state\":\"ACTIVA\"}")))
                .andExpect(status().isNotFound());
        mockMvc.perform(platform(post("/api/platform/stores/999999999/pos-keys/x/revoke")))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/platform/stores/" + storeId + "/pos-connection")
                        .contentType("application/json").content("{\"seq\":1,\"state\":\"ACTIVA\"}"))
                .andExpect(status().isUnauthorized());
    }
}
