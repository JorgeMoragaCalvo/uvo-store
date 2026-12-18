package org.uvo.uvostore.platform;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.PosConnectionKey;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.PosConnectionKeyRepository;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.support.AuditRows;
import org.uvo.uvostore.support.IntegrationTestSupport;
import org.uvo.uvostore.support.PosSigning;
import org.uvo.uvostore.support.WithPosIntegration;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POS-6. El alta de una tienda desde UvoPOS: cuando una empresa activa el módulo, su backend llama a
 * {@code POST /api/platform/stores} con el bloque {@code pos}, y en el mismo paso se crean la tienda, la conexión con
 * las dos llaves que generó el POS, los ajustes que la hacen operativa y la invitación del dueño.
 *
 * <p>Lo que más importa es que el alta sea <b>idempotente</b>: el POS la reintenta si no le llega la respuesta, y un
 * reintento no puede duplicar nada ni pisar lo que hay. La carrera entre dos reintentos simultáneos y el correo
 * después del commit están en {@code StoreOnboardingCommitTest}, que confirma transacciones.
 */
@WithPosIntegration
class PosStoreOnboardingTest extends IntegrationTestSupport {

    @Value("${app.platform-api-key}")
    private String platformKey;

    @Autowired
    private PosConnectionRepository connectionRepository;
    @Autowired
    private PosConnectionKeyRepository keyRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private OutboxMessageRepository outboxRepository;
    @PersistenceContext
    private EntityManager entityManager;

    @Test
    @DisplayName("Crea la tienda, la conexión con las dos llaves del POS, sus ajustes y el dueño invitado")
    void createsTheStoreTheConnectionTheSettingsAndAPendingOwner() throws Exception {
        Alta alta = Alta.nueva();

        mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(true))
                .andExpect(jsonPath("$.slug").value(alta.slug()))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        Store store = storeRepository.findBySlug(alta.slug()).orElseThrow();
        PosConnection connection = connectionRepository.findByCompanyId(alta.companyId()).orElseThrow();
        assertThat(connection.getStore().getId()).isEqualTo(store.getId());
        assertThat(connection.isActive()).isTrue();
        assertThat(connection.getConnectedAt()).isNotNull();
        assertThat(connection.getApiUrl()).isEqualTo(alta.apiUrl());
        assertThat(key(PosConnectionKey.Direction.OUTBOUND, alta.outboundKeyId()).getSecret()).isEqualTo(alta.outboundSecret());
        assertThat(key(PosConnectionKey.Direction.INBOUND, alta.inboundKeyId()).getSecret()).isEqualTo(alta.inboundSecret());

        // Sin pos_sync_enabled, PosIntegrationPolicy trata la tienda como apagada aunque tenga conexión.
        assertThat(settingRepository.findByStoreIdAndSettingKey(store.getId(), "pos_sync_enabled"))
                .hasValueSatisfying(s -> assertThat(s.getValue()).isEqualTo("true"));
        assertThat(settingRepository.findByStoreIdAndSettingKey(store.getId(), "pos_api_url"))
                .hasValueSatisfying(s -> assertThat(s.getValue()).isEqualTo(alta.apiUrl()));

        User owner = userRepository.findById(store.getOwnerUserId()).orElseThrow();
        assertThat(owner.getEmail()).isEqualTo(alta.email());
        assertThat(owner.getPassword()).isNull();
        assertThat(owner.getInvitationToken()).isNotNull();
        assertThat(outboxRepository.findByUserIdOrderByIdDesc(owner.getId()))
                .singleElement().satisfies(message ->
                        assertThat(message.getType()).isEqualTo(OutboxType.ADMIN_INVITATION_EMAIL));
    }

    @Test
    @DisplayName("Los secretos se guardan cifrados y la respuesta no los lleva")
    void theSecretsAreEncryptedAtRestAndNeverReturned() throws Exception {
        Alta alta = Alta.nueva();

        String response = mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        // Los generó el POS y ya los tiene: devolverlos solo los pondría en otro log.
        assertThat(response).doesNotContain(alta.outboundSecret()).doesNotContain(alta.inboundSecret());

        entityManager.flush();
        String storedOut = jdbcTemplate.queryForObject(
                "select secret from pos_connection_keys where key_id = ?", String.class, alta.outboundKeyId());
        String storedIn = jdbcTemplate.queryForObject(
                "select secret from pos_connection_keys where key_id = ?", String.class, alta.inboundKeyId());
        assertThat(storedOut).isNotEqualTo(alta.outboundSecret()).doesNotContain(alta.outboundSecret());
        assertThat(storedIn).isNotEqualTo(alta.inboundSecret()).doesNotContain(alta.inboundSecret());
    }

    @Test
    @DisplayName("El POS puede decir el rubro; un reintento con otro no cambia la tienda ni le agrega nada")
    void aRetryWithAnotherBusinessTypeChangesNothing() throws Exception {
        Alta alta = Alta.nueva();
        String first = mockMvc.perform(onboard(alta.bodyWithType("APPAREL")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.businessType").value("APPAREL"))
                .andReturn().getResponse().getContentAsString();
        long storeId = objectMapper.readTree(first).get("storeId").asLong();

        mockMvc.perform(onboard(alta.bodyWithType("FOOTWEAR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.businessType").value("APPAREL"));

        assertThat(attributeRepository.findByStoreIdAndSlug(storeId, "talla")).isPresent();
        assertThat(attributeRepository.findByStoreIdAndSlug(storeId, "numero")).isEmpty();
    }

    @Test
    @DisplayName("Un reintento con el mismo cuerpo devuelve la misma tienda y no duplica nada")
    void aRetryWithTheSameBodyDuplicatesNothing() throws Exception {
        Alta alta = Alta.nueva();
        String first = mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long stores = storeRepository.count();
        long users = userRepository.count();
        long roles = roleRepository.count();
        long connections = connectionRepository.count();
        long settings = settingRepository.count();

        String second = mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andReturn().getResponse().getContentAsString();

        assertThat(objectMapper.readTree(second).get("storeId").asLong())
                .isEqualTo(objectMapper.readTree(first).get("storeId").asLong());
        assertThat(objectMapper.readTree(second).get("adminUserId").asLong())
                .isEqualTo(objectMapper.readTree(first).get("adminUserId").asLong());
        assertThat(storeRepository.count()).isEqualTo(stores);
        assertThat(userRepository.count()).isEqualTo(users);
        assertThat(roleRepository.count()).isEqualTo(roles);
        assertThat(connectionRepository.count()).isEqualTo(connections);
        assertThat(settingRepository.count()).isEqualTo(settings);
        // Y una sola invitación: el reintento no le manda otro correo al dueño.
        assertThat(outboxRepository.findByUserIdOrderByIdDesc(objectMapper.readTree(first).get("adminUserId").asLong()))
                .hasSize(1);
        // PROD-18. Y una sola fila de alta: el reintento no escribe nada, tampoco en la auditoría.
        assertThat(AuditRows.forStore(jdbcTemplate, objectMapper.readTree(first).get("storeId").asLong(), "STORE_CREATE"))
                .singleElement()
                .satisfies(row -> assertThat(row.json().path("posCompanyId").asLong()).isEqualTo(alta.companyId()));
    }

    @Test
    @DisplayName("PROD-23: un reintento sobre una tienda suspendida no la reactiva, y la respuesta lo dice")
    void aRetryOnASuspendedStoreDoesNotReactivateIt() throws Exception {
        // Si el POS vuelve a activar el módulo, el reintento del alta le devuelve la tienda con SUSPENDED, y el POS
        // tiene que reactivarla de forma explícita: un reintento atrasado no puede revivir una tienda suspendida.
        Alta alta = Alta.nueva();
        mockMvc.perform(onboard(alta.body())).andExpect(status().isOk());
        Store store = storeRepository.findBySlug(alta.slug()).orElseThrow();
        mockMvc.perform(post("/api/platform/stores/" + store.getId() + "/suspend")
                        .header("X-Platform-Key", platformKey)
                        .contentType("application/json")
                        .content("{\"reason\":\"MODULE_DEACTIVATED\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.status").value("SUSPENDED"));

        assertThat(storeRepository.findById(store.getId()).orElseThrow().isSuspended()).isTrue();
    }

    @Test
    @DisplayName("Un reintento con otros secretos se rechaza y no cambia la conexión")
    void aRetryWithOtherSecretsIsRejectedAndChangesNothing() throws Exception {
        // Si el reintento actualizara los secretos, uno atrasado de una activación anterior volvería a poner unos que
        // el POS ya no tiene, y ninguna llamada autenticaría más.
        Alta alta = Alta.nueva();
        mockMvc.perform(onboard(alta.body())).andExpect(status().isOk());

        Alta otherSecrets = alta.withSecrets(PosSigning.secret("otro-out-" + alta.companyId()),
                PosSigning.secret("otro-in-" + alta.companyId()));
        mockMvc.perform(onboard(otherSecrets.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("otras credenciales")));

        assertThat(key(PosConnectionKey.Direction.OUTBOUND, alta.outboundKeyId()).getSecret()).isEqualTo(alta.outboundSecret());
        assertThat(key(PosConnectionKey.Direction.INBOUND, alta.inboundKeyId()).getSecret()).isEqualTo(alta.inboundSecret());
    }

    @Test
    @DisplayName("Un reintento con otro correo de dueño se rechaza")
    void aRetryWithAnotherOwnerEmailIsRejected() throws Exception {
        Alta alta = Alta.nueva();
        mockMvc.perform(onboard(alta.body())).andExpect(status().isOk());

        mockMvc.perform(onboard(alta.withEmail("otro-" + alta.email()).body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("otras credenciales")));
    }

    @Test
    @DisplayName("El correo del dueño se compara sin distinguir mayúsculas")
    void theOwnerEmailIsComparedIgnoringCase() throws Exception {
        Alta alta = Alta.nueva();
        mockMvc.perform(onboard(alta.body())).andExpect(status().isOk());

        mockMvc.perform(onboard(alta.withEmail(alta.email().toUpperCase()).body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false));
    }

    @Test
    @DisplayName("Una empresa que ya tiene tienda no puede dar de alta otra")
    void aCompanyCannotOnboardASecondStore() throws Exception {
        Alta alta = Alta.nueva();
        mockMvc.perform(onboard(alta.body())).andExpect(status().isOk());
        String otherSlug = "pos6-otra-" + nextSeq();

        mockMvc.perform(onboard(alta.withSlug(otherSlug).body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("ya tiene la tienda " + alta.slug())));

        assertThat(storeRepository.existsBySlug(otherSlug)).isFalse();
    }

    @Test
    @DisplayName("Una empresa nueva con el nick de otra tienda recibe el error de siempre")
    void aNewCompanyWithATakenSlugIsRejected() throws Exception {
        Store existing = createStore("pos6-ocupada");

        mockMvc.perform(onboard(Alta.nueva().withSlug(existing.getSlug()).body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Ese nick ya está en uso"));
    }

    @Test
    @DisplayName("Las dos llaves tienen que ser distintas, y de verdad secretos")
    void theTwoKeysMustBeDistinctAndRealSecrets() throws Exception {
        Alta alta = Alta.nueva();

        // La misma llave en las dos direcciones: una fuga de un lado dejaría hacerse pasar por el otro (§2).
        mockMvc.perform(onboard(alta.withSecrets(alta.outboundSecret(), alta.outboundSecret()).body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("distintos")));

        // Corto: lo genera una máquina, no lo teclea nadie.
        mockMvc.perform(onboard(alta.withSecrets("c2hvcnQ=", alta.inboundSecret()).body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("32")));

        assertThat(storeRepository.existsBySlug(alta.slug())).isFalse();
        assertThat(connectionRepository.findByCompanyId(alta.companyId())).isEmpty();
    }

    static Stream<Arguments> invalidPosBlocks() {
        Alta base = Alta.nueva();
        return Stream.of(
                Arguments.of("secreto que no es base64", base.withSecrets("no es base64 !!", base.inboundSecret()).body(),
                        "no es base64 !!"),
                Arguments.of("sin empresa", base.body().replace("\"companyId\": " + base.companyId() + ",", ""), null),
                Arguments.of("URL que no es http", base.withApiUrl("ftp://pos.internal").body(), null),
                Arguments.of("sin llave tienda→POS",
                        base.body().replace("\"outboundKeyId\": \"" + base.outboundKeyId() + "\",", ""), null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidPosBlocks")
    @DisplayName("Un bloque pos mal formado responde 400, sin crear nada y sin repetir el valor recibido")
    void anInvalidPosBlockIsRejected(String label, String body, String secretValue) throws Exception {
        String response = mockMvc.perform(onboard(body))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        if (secretValue != null) {
            assertThat(response).doesNotContain(secretValue);
        }
        String slug = objectMapper.readTree(body).get("slug").asText();
        assertThat(storeRepository.existsBySlug(slug)).isFalse();
    }

    @Test
    @DisplayName("Con su llave POS→tienda, el POS empuja el catálogo a la tienda nueva por /api/sync/product")
    void theNewConnectionAcceptsTheCatalogRightAway() throws Exception {
        // El recorrido entero del alta: lo único que el POS hace después es empujar sus productos con el token que
        // generó, por el camino de siempre.
        Alta alta = Alta.nueva();
        mockMvc.perform(onboard(alta.body())).andExpect(status().isOk());
        long externalId = nextSeq();

        mockMvc.perform(PosSigning.signedPost("/api/sync/product", """
                                {"companyId":%d,"externalId":%d,"sku":"POS6-%d","name":"Cafe en grano","version":1,
                                 "price":8990,"stock":12,"categoryName":"Café"}"""
                                .formatted(alta.companyId(), externalId, externalId),
                        String.valueOf(alta.companyId()), alta.inboundKeyId(), alta.inboundSecret(),
                        System.currentTimeMillis() / 1000, org.uvo.uvostore.security.UvoHmac.newNonce()))
                .andExpect(status().isOk());

        Store store = storeRepository.findBySlug(alta.slug()).orElseThrow();
        assertThat(productRepository.findByStoreIdAndSlug(store.getId(), "cafe-en-grano"))
                .hasValueSatisfying((Product product) -> assertThat(product.getStock()).isEqualTo(12));
    }

    private org.springframework.test.web.servlet.RequestBuilder onboard(String body) {
        return post("/api/platform/stores")
                .header("X-Platform-Key", platformKey)
                .contentType("application/json")
                .content(body);
    }

    private PosConnectionKey key(PosConnectionKey.Direction direction, String keyId) {
        PosConnectionKey key = keyRepository.findWithConnection(direction, keyId).orElseThrow();
        entityManager.refresh(key);
        return key;
    }

    /** Un alta desde el POS, con valores únicos por test. */
    private record Alta(String slug, String email, long companyId, String apiUrl, String outboundKeyId,
                        String outboundSecret, String inboundKeyId, String inboundSecret) {

        static Alta nueva() {
            long seq = nextSeq();
            long companyId = 880_000_000L + seq;
            return new Alta("pos6-" + seq, "dueno-" + seq + "@test.local", companyId, "http://pos.internal/api",
                    "pos-" + companyId + "-tienda", PosSigning.secret("out-" + companyId),
                    "pos-" + companyId + "-pos", PosSigning.secret("in-" + companyId));
        }

        Alta withSecrets(String newOutbound, String newInbound) {
            return new Alta(slug, email, companyId, apiUrl, outboundKeyId, newOutbound, inboundKeyId, newInbound);
        }

        Alta withEmail(String newEmail) {
            return new Alta(slug, newEmail, companyId, apiUrl, outboundKeyId, outboundSecret, inboundKeyId, inboundSecret);
        }

        Alta withSlug(String newSlug) {
            return new Alta(newSlug, email, companyId, apiUrl, outboundKeyId, outboundSecret, inboundKeyId, inboundSecret);
        }

        Alta withApiUrl(String newApiUrl) {
            return new Alta(slug, email, companyId, newApiUrl, outboundKeyId, outboundSecret, inboundKeyId, inboundSecret);
        }

        String bodyWithType(String businessType) {
            return body().replace("\"adminName\"", "\"businessType\": \"" + businessType + "\", \"adminName\"");
        }

        String body() {
            return """
                    {
                      "slug": "%s",
                      "domain": "",
                      "storeName": "Tienda del POS",
                      "adminName": "Dueño",
                      "adminEmail": "%s",
                      "pos": {
                        "companyId": %d,
                        "companyName": "Empresa del POS",
                        "apiUrl": "%s",
                        "outboundKeyId": "%s",
                        "outboundSecret": "%s",
                        "inboundKeyId": "%s",
                        "inboundSecret": "%s"
                      }
                    }""".formatted(slug, email, companyId, apiUrl, outboundKeyId, outboundSecret, inboundKeyId,
                    inboundSecret);
        }
    }
}
