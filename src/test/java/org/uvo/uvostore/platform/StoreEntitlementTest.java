package org.uvo.uvostore.platform;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;
import org.uvo.uvostore.support.PosSigning;
import org.uvo.uvostore.support.WithPosIntegration;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F3, contrato v2 §11: el derecho de uso firmado por AlfozAPI, su verificación y lo que bloquea en la tienda.
 * El par Ed25519 es de prueba, generado solo para esta clase.
 */
@WithPosIntegration
@TestPropertySource(properties = {
        "app.pos.entitlement.public-keys=prueba-2026=" + StoreEntitlementTest.PUBLIC_KEY,
        "app.pos.entitlement.pull.enabled=false"})
@DisplayName("Tienda: derecho de uso según la suscripción en AlfozAPI (F3)")
class StoreEntitlementTest extends IntegrationTestSupport {

    static final String PUBLIC_KEY = "MCowBQYDK2VwAyEApyqaf9ITx8pnQJzwJcro0jXRpiN/d0kfTp9JwmhUA/8=";
    static final String PRIVATE_KEY = "MC4CAQAwBQYDK2VwBCIEIDDw9UZfnvR6/1vmLN/6tPtWNHghCGanwxd3yzoEV8hr";

    @Value("${app.platform-api-key}")
    private String platformKey;
    @Autowired
    private JdbcTemplate jdbc;
    @PersistenceContext
    private EntityManager entityManager;

    private long companyId;
    private long storeId;
    private Store store;

    @BeforeEach
    void onboard() throws Exception {
        long seq = nextSeq();
        companyId = 880_000_000L + seq;
        String body = """
                {"slug":"f3-%d","domain":"","storeName":"Tienda F3","adminName":"Dueño","adminEmail":"f3-%d@test.local",
                 "pos":{"companyId":%d,"companyName":"Empresa F3","apiUrl":"https://api.uvo.test",
                        "outboundKeyId":"ec%d-in-aaaa","outboundSecret":"%s","inboundKeyId":"ec%d-out-bbbb",
                        "inboundSecret":"%s","contract":2,"state":"ACTIVA"}}"""
                .formatted(seq, seq, companyId, companyId, PosSigning.secret("out-" + companyId), companyId,
                        PosSigning.secret("in-" + companyId));
        String response = mockMvc.perform(platform(post("/api/platform/stores").contentType("application/json")
                        .content(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        storeId = objectMapper.readTree(response).get("storeId").asLong();
        store = storeRepository.findById(storeId).orElseThrow();
    }

    private RequestBuilder platform(MockHttpServletRequestBuilder builder) {
        return builder.header("X-Platform-Key", platformKey).header("X-Platform-Operator", "alfozapi");
    }

    private RequestBuilder push(String token) {
        return platform(put("/api/platform/stores/" + storeId + "/entitlement").contentType("application/json")
                .content("{\"token\":\"" + token + "\"}"));
    }

    private Map<String, Object> claims(String state, long seq) {
        long iat = Instant.now().getEpochSecond();
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("company_id", companyId);
        c.put("store_id", storeId);
        c.put("state", state);
        c.put("since", OffsetDateTime.now(ZoneOffset.ofHours(-3)).toString());
        c.put("restrict_at", null);
        c.put("suspend_at", null);
        c.put("retention_until", null);
        c.put("grace_until", null);
        c.put("iat", iat);
        c.put("exp", iat + 86_400);
        c.put("seq", seq);
        return c;
    }

    private String sign(Map<String, Object> claims, String kid, PrivateKey key) throws Exception {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String head = b64.encodeToString(objectMapper.writeValueAsBytes(Map.of("alg", "EdDSA", "kid", kid)));
        String payload = b64.encodeToString(objectMapper.writeValueAsBytes(claims));
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(key);
        s.update((head + "." + payload).getBytes(StandardCharsets.US_ASCII));
        return head + "." + payload + "." + b64.encodeToString(s.sign());
    }

    private String token(String state, long seq) throws Exception {
        return sign(claims(state, seq), "prueba-2026", privateKey());
    }

    private static PrivateKey privateKey() throws Exception {
        return KeyFactory.getInstance("Ed25519")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(PRIVATE_KEY)));
    }

    private Map<String, Object> row() {
        entityManager.flush();
        return jdbc.queryForMap("SELECT billing_state, billing_seq, billing_token_expires_at FROM stores WHERE id = ?",
                storeId);
    }

    private String admin() throws Exception {
        User user = createAdmin(store, "f3");
        return loginAdmin(store, user);
    }

    private void setBilling(String state) {
        entityManager.flush();
        jdbc.update("UPDATE stores SET billing_state = ?, billing_seq = 1, billing_token_expires_at = ? WHERE id = ?",
                state, java.sql.Timestamp.from(Instant.now().plusSeconds(3600)), storeId);
        entityManager.clear();
    }

    @Test
    @DisplayName("empuje: aplica uno nuevo, renueva el vencimiento con el mismo seq e ignora uno más viejo; audita el cambio")
    void push() throws Exception {
        mockMvc.perform(push(token("ACTIVA", 5))).andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true)).andExpect(jsonPath("$.state").value("ACTIVA"));
        assertThat(row().get("billing_state")).isEqualTo("ACTIVA");
        assertThat(((Number) row().get("billing_seq")).longValue()).isEqualTo(5);

        mockMvc.perform(push(token("ACTIVA", 5))).andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false)).andExpect(jsonPath("$.reason").value("already_applied"));
        mockMvc.perform(push(token("SUSPENDIDA", 4))).andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false)).andExpect(jsonPath("$.reason").value("stale"));
        assertThat(row().get("billing_state")).isEqualTo("ACTIVA");

        mockMvc.perform(push(token("AVISO", 6))).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("AVISO"));
        assertThat(auditRows(store, "STORE_BILLING_UPDATE")).hasSize(2);
    }

    @Test
    @DisplayName("rechaza firma ajena, kid desconocido, otra tienda, otra empresa y vencido, sin escribir nada")
    void rejects() throws Exception {
        PrivateKey other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPrivate();
        mockMvc.perform(push(sign(claims("ACTIVA", 1), "prueba-2026", other))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("firma")));
        mockMvc.perform(push(sign(claims("ACTIVA", 1), "otra", privateKey()))).andExpect(status().isBadRequest());

        Map<String, Object> otherStore = claims("ACTIVA", 1);
        otherStore.put("store_id", storeId + 1);
        mockMvc.perform(push(sign(otherStore, "prueba-2026", privateKey()))).andExpect(status().isBadRequest());

        Map<String, Object> otherCompany = claims("ACTIVA", 1);
        otherCompany.put("company_id", companyId + 1);
        mockMvc.perform(push(sign(otherCompany, "prueba-2026", privateKey()))).andExpect(status().isBadRequest());

        Map<String, Object> expired = claims("ACTIVA", 1);
        expired.put("exp", Instant.now().minusSeconds(10).getEpochSecond());
        mockMvc.perform(push(sign(expired, "prueba-2026", privateKey()))).andExpect(status().isBadRequest());

        mockMvc.perform(push("no.es.un-token!")).andExpect(status().isBadRequest());
        assertThat(row().get("billing_state")).isNull();
        mockMvc.perform(platform(put("/api/platform/stores/999999999/entitlement").contentType("application/json")
                .content("{\"token\":\"" + token("ACTIVA", 1) + "\"}"))).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("SUSPENDIDA: la vitrina responde 503 y el panel solo deja ver la suscripción, los pedidos y reembolsar")
    void suspended() throws Exception {
        String admin = admin();
        setBilling("SUSPENDIDA");
        mockMvc.perform(get("/api/v1/products").header("Host", hostHeader(store)))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Retry-After", "3600"))
                .andExpect(jsonPath("$.code").value("STORE_UNAVAILABLE"));
        mockMvc.perform(get("/api/v1/webpay/return").header("Host", hostHeader(store)))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(503));
        mockMvc.perform(get("/api/admin/products").header("Host", hostHeader(store)).header("Authorization", "Bearer " + admin))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("BILLING_SUSPENDED"));
        mockMvc.perform(get("/api/admin/orders").header("Host", hostHeader(store)).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/billing").header("Host", hostHeader(store)).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("SUSPENDIDA"))
                .andExpect(jsonPath("$.managed").value(true));
    }

    @Test
    @DisplayName("RESTRINGIDA: la vitrina sigue vendiendo; el panel lee todo y solo escribe pedidos")
    void restricted() throws Exception {
        String admin = admin();
        setBilling("RESTRINGIDA");
        mockMvc.perform(get("/api/v1/products").header("Host", hostHeader(store))).andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/products").header("Host", hostHeader(store)).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/admin/categories").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + admin).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("BILLING_RESTRICTED"));
        mockMvc.perform(post("/api/admin/orders/999999/mark-shipped").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + admin))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(403));
    }

    @Test
    @DisplayName("72 h sin un derecho vigente: queda RESTRINGIDA (nunca SUSPENDIDA) y el panel lo dice")
    void stale() throws Exception {
        String admin = admin();
        entityManager.flush();
        jdbc.update("UPDATE stores SET billing_state = 'ACTIVA', billing_seq = 1, billing_token_expires_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(73 * 3600)), storeId);
        entityManager.clear();
        mockMvc.perform(get("/api/admin/billing").header("Host", hostHeader(store)).header("Authorization", "Bearer " + admin))
                .andExpect(jsonPath("$.state").value("RESTRINGIDA")).andExpect(jsonPath("$.stale").value(true));
        mockMvc.perform(get("/api/v1/products").header("Host", hostHeader(store))).andExpect(status().isOk());
        mockMvc.perform(post("/api/admin/categories").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + admin).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("sin derecho recibido nunca (tiendas sin POS v2): opera normal")
    void unmanaged() throws Exception {
        String admin = admin();
        mockMvc.perform(get("/api/admin/billing").header("Host", hostHeader(store)).header("Authorization", "Bearer " + admin))
                .andExpect(jsonPath("$.state").value("ACTIVA")).andExpect(jsonPath("$.managed").value(false));
        mockMvc.perform(get("/api/v1/products").header("Host", hostHeader(store))).andExpect(status().isOk());
    }
}
