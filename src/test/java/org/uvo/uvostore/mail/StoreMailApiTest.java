package org.uvo.uvostore.mail;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.support.AuditRows;
import org.uvo.uvostore.support.IntegrationTestSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * V49. «Correo» en el panel de la tienda y su lado de plataforma: toda tienda parte sin servicio, el SMTP propio se
 * valida y su contraseña no sale, los planes los define la plataforma y una tienda los contrata.
 */
class StoreMailApiTest extends IntegrationTestSupport {

    @Value("${app.platform-api-key}")
    private String platformKey;

    private Store store;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        store = createStore("correo");
        User admin = createAdmin(store, "correo");
        token = loginAdmin(store, admin);
    }

    @Test
    @DisplayName("Una tienda parte sin servicio de correo")
    void aStoreStartsWithoutMail() throws Exception {
        mockMvc.perform(admin(get("/api/admin/mail")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("NONE"))
                .andExpect(jsonPath("$.subscription").doesNotExist())
                .andExpect(jsonPath("$.sendSaleDocument").value(true))
                .andExpect(jsonPath("$.smtpPasswordSet").value(false));
    }

    @Test
    @DisplayName("El SMTP propio no puede apuntar a la red interna, a otro puerto ni ir sin cifrar")
    void ownSmtpIsGuarded() throws Exception {
        mockMvc.perform(admin(put("/api/admin/mail")).content(smtp("127.0.0.1", 587, "STARTTLS", "clave")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("dirección interna")));
        mockMvc.perform(admin(put("/api/admin/mail")).content(smtp("10.1.2.3", 587, "STARTTLS", "clave")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(admin(put("/api/admin/mail")).content(smtp("8.8.8.8", 8081, "STARTTLS", "clave")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("no es de correo")));
        mockMvc.perform(admin(put("/api/admin/mail")).content(smtp("8.8.8.8", 25, "NONE", "clave")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("STARTTLS o SSL")));
        mockMvc.perform(admin(put("/api/admin/mail")).content(smtp("8.8.8.8", 587, "STARTTLS", null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Falta la contraseña")));
        assertThat(auditRows(store, "MAIL_SETTINGS_UPDATE")).isEmpty();
    }

    @Test
    @DisplayName("La contraseña del SMTP se guarda cifrada, no vuelve al panel ni a la auditoría, y se conserva si no se manda")
    void ownSmtpPasswordStaysSecret() throws Exception {
        String response = mockMvc.perform(admin(put("/api/admin/mail"))
                        .content(smtp("8.8.8.8", 587, "STARTTLS", "clave-muy-secreta")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("OWN_SMTP"))
                .andExpect(jsonPath("$.smtpPasswordSet").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("clave-muy-secreta");
        String stored = jdbcTemplate.queryForObject(
                "SELECT smtp_password FROM store_mail_settings WHERE store_id = ?", String.class, store.getId());
        assertThat(stored).isNotBlank().doesNotContain("clave-muy-secreta");

        AuditRows.Row row = auditRow(store, "MAIL_SETTINGS_UPDATE");
        assertThat(row.details()).doesNotContain("clave-muy-secreta");
        assertThat(row.json().get("changes").get("smtpPassword").asText()).isEqualTo("set");

        // Sin contraseña en el envío se conserva la guardada.
        mockMvc.perform(admin(put("/api/admin/mail")).content(smtp("8.8.8.8", 465, "SSL", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.smtpPort").value(465))
                .andExpect(jsonPath("$.smtpPasswordSet").value(true));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT smtp_password FROM store_mail_settings WHERE store_id = ?", String.class, store.getId()))
                .isNotNull();
    }

    @Test
    @DisplayName("Sin plan contratado no se puede elegir el servicio de la plataforma")
    void platformNeedsAPlan() throws Exception {
        mockMvc.perform(admin(put("/api/admin/mail")).content("{\"mode\":\"PLATFORM\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("contrata un plan")));
    }

    @Test
    @DisplayName("La plataforma define los planes; la tienda contrata uno y queda con su precio y su cuota")
    void aStoreContractsAPlatformPlan() throws Exception {
        long seq = nextSeq();
        String code = "basico-" + seq;
        mockMvc.perform(platform(post("/api/platform/mail/plans"))
                        .content("{\"code\":\"Mal Codigo\",\"name\":\"x\",\"monthlyQuota\":10,\"monthlyPrice\":1}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(platform(post("/api/platform/mail/plans"))
                        .content("{\"code\":\"x-" + seq + "\",\"name\":\"x\",\"monthlyQuota\":0,\"monthlyPrice\":1}"))
                .andExpect(status().isBadRequest());
        String plan = mockMvc.perform(platform(post("/api/platform/mail/plans"))
                        .content("{\"code\":\"" + code + "\",\"name\":\"Básico\",\"monthlyQuota\":500,\"monthlyPrice\":4990}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true))
                .andReturn().getResponse().getContentAsString();
        long planId = objectMapper.readTree(plan).get("id").asLong();

        mockMvc.perform(admin(get("/api/admin/mail")))
                .andExpect(jsonPath("$.plans[?(@.code == '" + code + "')].monthlyPrice").value(4990));

        mockMvc.perform(admin(post("/api/admin/mail/subscription")).content("{\"planId\":" + planId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("PLATFORM"))
                .andExpect(jsonPath("$.subscription.planName").value("Básico"))
                .andExpect(jsonPath("$.subscription.monthlyQuota").value(500))
                .andExpect(jsonPath("$.subscription.status").value("ACTIVE"));
        mockMvc.perform(admin(post("/api/admin/mail/subscription")).content("{\"planId\":" + planId + "}"))
                .andExpect(status().isBadRequest());

        // Subir el precio después no cambia lo contratado.
        mockMvc.perform(platform(put("/api/platform/mail/plans/" + planId))
                        .content("{\"name\":\"Básico\",\"monthlyQuota\":500,\"monthlyPrice\":5990}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.monthlyPrice").value(5990));
        mockMvc.perform(admin(get("/api/admin/mail")))
                .andExpect(jsonPath("$.subscription.monthlyPrice").value(4990));

        // Para cobrar: aparece en el mes, con lo enviado.
        String billing = mockMvc.perform(platform(get("/api/platform/mail/subscriptions")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode line = null;
        for (JsonNode node : objectMapper.readTree(billing)) {
            if (node.get("subscription").get("storeId").asLong() == store.getId()) {
                line = node;
            }
        }
        assertThat(line).isNotNull();
        assertThat(line.get("sentInPeriod").asInt()).isZero();

        // Cancelar lo deja vigente hasta fin de mes.
        mockMvc.perform(admin(delete("/api/admin/mail/subscription")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subscription.status").value("CANCELLED"))
                .andExpect(jsonPath("$.subscription.endsAt").exists())
                .andExpect(jsonPath("$.mode").value("PLATFORM"));
        mockMvc.perform(admin(delete("/api/admin/mail/subscription")))
                .andExpect(status().isBadRequest());

        assertThat(auditRows(store, "MAIL_SUBSCRIPTION_UPDATE")).hasSize(2);
        Long planAudits = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM audit_events
                WHERE action = 'MAIL_PLAN_UPDATE' AND target_type = 'MAIL_PLAN' AND target_id = ? AND store_id IS NULL
                """, Long.class, planId);
        assertThat(planAudits).isEqualTo(2L);
    }

    @Test
    @DisplayName("Un plan desactivado no se ofrece ni se puede contratar")
    void anInactivePlanIsNotOffered() throws Exception {
        String code = "inactivo-" + nextSeq();
        String plan = mockMvc.perform(platform(post("/api/platform/mail/plans"))
                        .content("{\"code\":\"" + code + "\",\"name\":\"Viejo\",\"monthlyQuota\":10,\"monthlyPrice\":0,\"active\":false}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long planId = objectMapper.readTree(plan).get("id").asLong();
        mockMvc.perform(admin(get("/api/admin/mail")))
                .andExpect(jsonPath("$.plans[?(@.code == '" + code + "')]").isEmpty());
        mockMvc.perform(admin(post("/api/admin/mail/subscription")).content("{\"planId\":" + planId + "}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("El dominio de envío lo fija la plataforma, solo el de la tienda o un subdominio suyo")
    void theSenderDomainComesFromTheDomainsPanel() throws Exception {
        String domain = "correo" + nextSeq() + ".cl";
        mockMvc.perform(platform(put("/api/platform/stores/" + store.getId() + "/mail-sender-domain"))
                        .content("{\"domain\":\"" + domain + "\",\"verified\":true}"))
                .andExpect(status().isBadRequest());
        // Por la entidad y no con SQL: la tienda está en el contexto de persistencia de la prueba.
        store.setDomain(domain);
        storeRepository.saveAndFlush(store);

        mockMvc.perform(platform(put("/api/platform/stores/" + store.getId() + "/mail-sender-domain"))
                        .content("{\"domain\":\"otra-tienda.cl\",\"verified\":true}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(platform(put("/api/platform/stores/" + store.getId() + "/mail-sender-domain"))
                        .content("{\"domain\":\"envios." + domain + "\",\"verified\":false}"))
                .andExpect(status().isNoContent());
        mockMvc.perform(admin(get("/api/admin/mail")))
                .andExpect(jsonPath("$.senderDomain").doesNotExist());
        mockMvc.perform(platform(put("/api/platform/stores/" + store.getId() + "/mail-sender-domain"))
                        .content("{\"domain\":\"envios." + domain + "\",\"verified\":true}"))
                .andExpect(status().isNoContent());
        mockMvc.perform(admin(get("/api/admin/mail")))
                .andExpect(jsonPath("$.senderDomain").value("envios." + domain));

        mockMvc.perform(platform(delete("/api/platform/stores/" + store.getId() + "/mail-sender-domain")))
                .andExpect(status().isNoContent());
        mockMvc.perform(admin(get("/api/admin/mail")))
                .andExpect(jsonPath("$.senderDomain").doesNotExist());
        assertThat(auditRows(store, "MAIL_SENDER_DOMAIN_UPDATE")).hasSize(3);
    }

    @Test
    @DisplayName("Ver y cambiar el correo pide los permisos de ajustes")
    void mailNeedsSettingsPermissions() throws Exception {
        User viewer = createAdminWithPermissions(store, "lector", "settings.view");
        String viewerToken = loginAdmin(store, viewer);
        mockMvc.perform(get("/api/admin/mail").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + viewerToken))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/admin/mail").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + viewerToken)
                        .contentType("application/json").content("{\"mode\":\"NONE\"}"))
                .andExpect(status().isForbidden());
    }

    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder builder) {
        return builder.header("Host", hostHeader(store)).header("Authorization", "Bearer " + token)
                .contentType("application/json");
    }

    private MockHttpServletRequestBuilder platform(MockHttpServletRequestBuilder builder) {
        return builder.header("X-Platform-Key", platformKey).header("X-Platform-Operator", "panel-dominios")
                .contentType("application/json");
    }

    private static String smtp(String host, int port, String security, String password) {
        return "{\"mode\":\"OWN_SMTP\",\"smtpHost\":\"" + host + "\",\"smtpPort\":" + port
                + ",\"smtpSecurity\":\"" + security + "\",\"smtpUsername\":\"envios@tienda.cl\""
                + (password == null ? "" : ",\"smtpPassword\":\"" + password + "\"")
                + ",\"fromEmail\":\"ventas@tienda.cl\",\"fromName\":\"Mi Tienda\"}";
    }
}
