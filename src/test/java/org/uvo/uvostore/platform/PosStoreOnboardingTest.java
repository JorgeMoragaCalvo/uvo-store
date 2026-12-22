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
    @DisplayName("Una empresa nueva con el nick de una tienda sin dueño no la adopta, y no deja conexión")
    void aNewCompanyCannotAdoptAStoreWithoutOwner() throws Exception {
        // Antes de la adopción este caso era «Ese nick ya está en uso». Ahora el nick existente entra en la adopción,
        // y sin dueño no hay correo que pruebe el derecho sobre la tienda.
        Store existing = createStore("pos6-ocupada");
        Alta alta = Alta.nueva().withSlug(existing.getSlug());

        mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "El correo del administrador no es el del dueño de la tienda " + existing.getSlug() + "."));

        assertThat(connectionRepository.findByCompanyId(alta.companyId())).isEmpty();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Adopción: conectar al POS una tienda que ya existía sin él (creada desde el panel de dominios).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Adopción: conecta la tienda existente con el correo de su dueño y no toca nada más")
    void adoptsAnExistingStoreWithItsOwnersEmail() throws Exception {
        Adoptable existing = adoptableStore("adopt-ok", "adopt-ok-" + nextSeq() + ".cl");
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail());

        String response = mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.storeId").value(existing.storeId()))
                .andExpect(jsonPath("$.slug").value(existing.slug()))
                .andExpect(jsonPath("$.adminUserId").value(existing.ownerId()))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain(alta.outboundSecret()).doesNotContain(alta.inboundSecret());

        entityManager.flush();
        entityManager.clear();
        PosConnection connection = connectionRepository.findByCompanyId(alta.companyId()).orElseThrow();
        assertThat(connection.getStore().getId()).isEqualTo(existing.storeId());
        assertThat(connection.isActive()).isTrue();
        assertThat(connection.getApiUrl()).isEqualTo(alta.apiUrl());
        assertThat(key(PosConnectionKey.Direction.OUTBOUND, alta.outboundKeyId()).getSecret()).isEqualTo(alta.outboundSecret());
        assertThat(key(PosConnectionKey.Direction.INBOUND, alta.inboundKeyId()).getSecret()).isEqualTo(alta.inboundSecret());

        // Los dos ajustes ya existían (los escribe cada guardado de «Ajustes generales»): se actualizan, sin duplicar.
        assertThat(settingRepository.findByStoreIdAndSettingKey(existing.storeId(), "pos_sync_enabled"))
                .hasValueSatisfying(s -> assertThat(s.getValue()).isEqualTo("true"));
        assertThat(settingRepository.findByStoreIdAndSettingKey(existing.storeId(), "pos_api_url"))
                .hasValueSatisfying(s -> assertThat(s.getValue()).isEqualTo(alta.apiUrl()));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM settings WHERE store_id = ? "
                + "AND key IN ('pos_sync_enabled', 'pos_api_url')", Integer.class, existing.storeId())).isEqualTo(2);

        // Ni el nombre, ni el dominio ni su verificación, ni el dueño ni su contraseña.
        Store store = storeRepository.findById(existing.storeId()).orElseThrow();
        assertThat(store.getName()).isEqualTo(existing.name());
        assertThat(store.getDomain()).isEqualTo(existing.domain());
        assertThat(store.getDomainVerifiedAt()).isEqualTo(existing.domainVerifiedAt());
        assertThat(store.getOwnerUserId()).isEqualTo(existing.ownerId());
        User owner = userRepository.findById(existing.ownerId()).orElseThrow();
        assertThat(owner.getPassword()).isEqualTo(existing.passwordHash());
        assertThat(owner.getInvitationToken()).isNull();
        assertThat(owner.getTokenVersion()).isEqualTo(existing.tokenVersion());
        // Ni invitación, ni ningún otro correo, ni el nombre del alta en los ajustes de la tienda.
        assertThat(outboxRepository.findByUserIdOrderByIdDesc(existing.ownerId())).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM outbox_messages WHERE store_id = ?",
                Integer.class, existing.storeId())).isZero();
        assertThat(settingRepository.findByStoreIdAndSettingKey(existing.storeId(), "store_name")).isEmpty();
    }

    @Test
    @DisplayName("Adopción: el correo del dueño se compara sin distinguir mayúsculas")
    void adoptionComparesTheOwnerEmailIgnoringCase() throws Exception {
        Adoptable existing = adoptableStore("adopt-case", null);

        mockMvc.perform(onboard(Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail().toUpperCase()).body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false));
    }

    @Test
    @DisplayName("Adopción: otro correo se rechaza sin repetir ningún correo y sin dejar conexión ni cambiar ajustes")
    void adoptionWithAnotherEmailIsRejected() throws Exception {
        Adoptable existing = adoptableStore("adopt-mail", null);
        Alta alta = Alta.nueva().withSlug(existing.slug());

        String response = mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "El correo del administrador no es el del dueño de la tienda " + existing.slug() + "."))
                .andReturn().getResponse().getContentAsString();

        assertThat(response).doesNotContain(existing.ownerEmail()).doesNotContain(alta.email());
        assertNotConnected(existing, alta);
    }

    @Test
    @DisplayName("Adopción: con el correo de otro administrador de la tienda, que no es el dueño, se rechaza")
    void adoptionWithAnotherAdminsEmailIsRejected() throws Exception {
        Adoptable existing = adoptableStore("adopt-admin", null);
        User otherAdmin = createAdmin(storeRepository.findById(existing.storeId()).orElseThrow(), "adopt-otro");
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(otherAdmin.getEmail());

        mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("no es el del dueño")));

        assertNotConnected(existing, alta);
    }

    @Test
    @DisplayName("Adopción: un dueño desactivado no prueba nada, y la tienda no se conecta")
    void adoptionWithAnInactiveOwnerIsRejected() throws Exception {
        Adoptable existing = adoptableStore("adopt-inactivo", null);
        User owner = userRepository.findById(existing.ownerId()).orElseThrow();
        owner.setActive(false);
        userRepository.save(owner);
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail());

        mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("está desactivado")));

        assertNotConnected(existing, alta);
    }

    @Test
    @DisplayName("Adopción: un dueño que es cuenta de otra tienda no cuenta como dueño")
    void adoptionWithAnOwnerFromAnotherStoreIsRejected() throws Exception {
        // owner_user_id no tiene clave foránea que lo ate a la tienda: si apuntara a la cuenta de otra tienda, su
        // correo no probaría nada sobre esta.
        Adoptable existing = adoptableStore("adopt-ajeno", null);
        User foreign = createAdmin(createStore("adopt-ajena"), "adopt-ajeno");
        Store store = storeRepository.findById(existing.storeId()).orElseThrow();
        store.setOwnerUserId(foreign.getId());
        storeRepository.save(store);
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(foreign.getEmail());

        mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("no es el del dueño")));

        assertNotConnected(existing, alta);
    }

    @Test
    @DisplayName("Adopción: una tienda que ya tiene conexión con el POS, activa o no, no se adopta otra vez")
    void aStoreThatAlreadyHasAConnectionIsNotAdopted() throws Exception {
        Adoptable existing = adoptableStore("adopt-ya", null);
        Alta first = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail());
        mockMvc.perform(onboard(first.body())).andExpect(status().isOk());

        Alta other = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail());
        mockMvc.perform(onboard(other.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "La tienda " + existing.slug() + " ya está conectada a otra empresa del POS."));

        // Tampoco si la conexión que tiene está desactivada: una conexión existente no se reemplaza por aquí.
        entityManager.flush();
        jdbcTemplate.update("UPDATE pos_connections SET is_active = false WHERE store_id = ?", existing.storeId());
        mockMvc.perform(onboard(other.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("ya está conectada a otra empresa")));

        assertThat(connectionRepository.findByCompanyId(other.companyId())).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM pos_connections WHERE store_id = ?",
                Integer.class, existing.storeId())).isEqualTo(1);
        assertThat(key(PosConnectionKey.Direction.OUTBOUND, first.outboundKeyId()).getSecret())
                .isEqualTo(first.outboundSecret());
    }

    @Test
    @DisplayName("Adopción: la prueba del correo va antes de decir si la tienda ya está conectada")
    void theOwnerProofComesBeforeRevealingAnExistingConnection() throws Exception {
        Adoptable existing = adoptableStore("adopt-orden", null);
        mockMvc.perform(onboard(Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail()).body()))
                .andExpect(status().isOk());

        // Una empresa sin el correo del dueño no se entera de que la tienda tiene conexión con otra.
        mockMvc.perform(onboard(Alta.nueva().withSlug(existing.slug()).body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("no es el del dueño")));
    }

    @Test
    @DisplayName("Adopción: un dominio distinto del de la tienda se rechaza")
    void adoptionWithAnotherDomainIsRejected() throws Exception {
        Adoptable withDomain = adoptableStore("adopt-dom", "adopt-dom-" + nextSeq() + ".cl");
        Alta alta = Alta.nueva().withSlug(withDomain.slug()).withEmail(withDomain.ownerEmail());

        mockMvc.perform(onboard(alta.bodyWithDomain("otro-" + withDomain.domain())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "La tienda " + withDomain.slug() + " usa otro dominio; deja el dominio vacío para conectarla."));
        assertNotConnected(withDomain, alta);

        // Y una tienda sin dominio propio tampoco toma uno por la adopción.
        Adoptable withoutDomain = adoptableStore("adopt-sindom", null);
        Alta second = Alta.nueva().withSlug(withoutDomain.slug()).withEmail(withoutDomain.ownerEmail());
        mockMvc.perform(onboard(second.bodyWithDomain("nuevo-" + nextSeq() + ".cl")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("usa otro dominio")));
        assertNotConnected(withoutDomain, second);
    }

    @Test
    @DisplayName("Adopción: el mismo dominio de la tienda se acepta y su verificación queda intacta")
    void adoptionWithTheSameDomainKeepsTheVerification() throws Exception {
        Adoptable existing = adoptableStore("adopt-mismo", "adopt-mismo-" + nextSeq() + ".cl");

        mockMvc.perform(onboard(Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail())
                        .bodyWithDomain(existing.domain())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.domain").value(existing.domain()));

        entityManager.flush();
        entityManager.clear();
        Store store = storeRepository.findById(existing.storeId()).orElseThrow();
        assertThat(store.getDomain()).isEqualTo(existing.domain());
        assertThat(store.getDomainVerifiedAt()).isEqualTo(existing.domainVerifiedAt());
    }

    @Test
    @DisplayName("Adopción: una tienda cerrada no se adopta")
    void aClosedStoreIsNotAdopted() throws Exception {
        Adoptable existing = adoptableStore("adopt-cerrada", null);
        jdbcTemplate.update("UPDATE stores SET status = 'CLOSED' WHERE id = ?", existing.storeId());
        entityManager.clear();
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail());

        mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("La tienda está cerrada"));

        assertThat(connectionRepository.findByCompanyId(alta.companyId())).isEmpty();
    }

    @Test
    @DisplayName("Adopción: una tienda suspendida se conecta y sigue suspendida, y la respuesta lo dice")
    void aSuspendedStoreIsAdoptedAndStaysSuspended() throws Exception {
        Adoptable existing = adoptableStore("adopt-susp", null);
        jdbcTemplate.update("UPDATE stores SET status = 'SUSPENDED' WHERE id = ?", existing.storeId());
        entityManager.clear();
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail());

        mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.status").value("SUSPENDED"));

        assertThat(connectionRepository.findByCompanyId(alta.companyId())).isPresent();
        assertThat(storeRepository.findById(existing.storeId()).orElseThrow().isSuspended()).isTrue();
    }

    @Test
    @DisplayName("Adopción: un reintento idéntico devuelve la misma tienda sin escribir nada; con otras llaves se rechaza")
    void aRetryAfterAdoptingIsIdempotent() throws Exception {
        Adoptable existing = adoptableStore("adopt-reint", null);
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail());
        mockMvc.perform(onboard(alta.body())).andExpect(status().isOk());
        entityManager.flush();
        long connections = connectionRepository.count();
        long keys = keyRepository.count();
        long settings = settingRepository.count();
        int audits = AuditRows.forStore(jdbcTemplate, existing.storeId()).size();

        mockMvc.perform(onboard(alta.body()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.storeId").value(existing.storeId()))
                .andExpect(jsonPath("$.adminUserId").value(existing.ownerId()));

        entityManager.flush();
        assertThat(connectionRepository.count()).isEqualTo(connections);
        assertThat(keyRepository.count()).isEqualTo(keys);
        assertThat(settingRepository.count()).isEqualTo(settings);
        assertThat(AuditRows.forStore(jdbcTemplate, existing.storeId())).hasSize(audits);

        Alta otherKeys = alta.withSecrets(PosSigning.secret("otra-out-" + alta.companyId()),
                PosSigning.secret("otra-in-" + alta.companyId()));
        mockMvc.perform(onboard(otherKeys.body()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("otras credenciales")));
        assertThat(key(PosConnectionKey.Direction.OUTBOUND, alta.outboundKeyId()).getSecret()).isEqualTo(alta.outboundSecret());
    }

    @Test
    @DisplayName("Sin bloque pos, el nick de una tienda que se podría adoptar sigue siendo «Ese nick ya está en uso»")
    void withoutPosATakenSlugIsStillRejected() throws Exception {
        Adoptable existing = adoptableStore("adopt-sinpos", null);
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail());

        mockMvc.perform(onboard(alta.bodyWithoutPos()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Ese nick ya está en uso"));

        assertNotConnected(existing, alta);
    }

    @Test
    @DisplayName("Adopción: queda una fila STORE_CREATE con origen POS_ADOPT, sin llaves, secretos ni URL")
    void adoptionLeavesAnAuditRowWithoutSecrets() throws Exception {
        Adoptable existing = adoptableStore("adopt-audit", null);
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail())
                .withApiUrl("http://pos.internal/api-" + nextSeq());

        mockMvc.perform(onboard(alta.body())).andExpect(status().isOk());

        entityManager.flush();
        AuditRows.Row row = AuditRows.single(jdbcTemplate, existing.storeId(), "STORE_CREATE");
        assertThat(row.targetType()).isEqualTo("STORE");
        assertThat(row.targetId()).isEqualTo(existing.storeId());
        assertThat(row.result()).isEqualTo("SUCCESS");
        assertThat(row.json().path("origin").asText()).isEqualTo("POS_ADOPT");
        assertThat(row.json().path("posCompanyId").asLong()).isEqualTo(alta.companyId());
        assertThat(row.json().path("ownerUserId").asLong()).isEqualTo(existing.ownerId());
        assertThat(row.details())
                .doesNotContain(alta.outboundSecret()).doesNotContain(alta.inboundSecret())
                .doesNotContain(alta.outboundKeyId()).doesNotContain(alta.inboundKeyId())
                .doesNotContain(alta.apiUrl()).doesNotContain(existing.ownerEmail());
        // El ajuste que la adopción encendió, de dónde venía.
        assertThat(row.details()).contains("posSyncEnabled");
    }

    @Test
    @DisplayName("Adopción: con su llave POS→tienda, el POS ya empuja productos a la tienda adoptada")
    void theAdoptedStoreAcceptsTheCatalogRightAway() throws Exception {
        Adoptable existing = adoptableStore("adopt-sync", null);
        Alta alta = Alta.nueva().withSlug(existing.slug()).withEmail(existing.ownerEmail());
        mockMvc.perform(onboard(alta.body())).andExpect(status().isOk());
        long externalId = nextSeq();

        mockMvc.perform(PosSigning.signedPost("/api/sync/product", """
                                {"companyId":%d,"externalId":%d,"sku":"ADOPT-%d","name":"Te verde","version":1,
                                 "price":4990,"stock":5,"categoryName":"Té"}"""
                                .formatted(alta.companyId(), externalId, externalId),
                        String.valueOf(alta.companyId()), alta.inboundKeyId(), alta.inboundSecret(),
                        System.currentTimeMillis() / 1000, org.uvo.uvostore.security.UvoHmac.newNonce()))
                .andExpect(status().isOk());

        assertThat(productRepository.findByStoreIdAndSlug(existing.storeId(), "te-verde"))
                .hasValueSatisfying((Product product) -> assertThat(product.getStock()).isEqualTo(5));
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

    /**
     * Una tienda como las que crea el panel de dominios: con dueño (con contraseña ya elegida), sin POS, y con los
     * ajustes que deja el primer guardado de «Ajustes generales» ({@code pos_sync_enabled=false}, URL vacía).
     */
    private Adoptable adoptableStore(String prefix, String domain) {
        Store store = createStore(prefix);
        User owner = createAdmin(store, prefix + "-dueno");
        store.setOwnerUserId(owner.getId());
        store.setDomain(domain);
        store.setDomainVerifiedAt(domain == null ? null : java.time.Instant.parse("2026-11-01T12:00:00Z"));
        storeRepository.save(store);
        saveSetting(store, "pos_sync_enabled", "false");
        saveSetting(store, "pos_api_url", "");
        entityManager.flush();
        return new Adoptable(store.getId(), store.getSlug(), store.getName(), domain, store.getDomainVerifiedAt(),
                owner.getId(), owner.getEmail(), owner.getPassword(), owner.getTokenVersion());
    }

    private void saveSetting(Store store, String key, String value) {
        org.uvo.uvostore.entity.settings.Setting setting = new org.uvo.uvostore.entity.settings.Setting();
        setting.setStore(store);
        setting.setSettingKey(key);
        setting.setValue(value);
        settingRepository.save(setting);
    }

    /** Un rechazo de adopción no deja conexión, ni llaves, ni le cambia los ajustes a la tienda. */
    private void assertNotConnected(Adoptable existing, Alta alta) {
        assertThat(connectionRepository.findByCompanyId(alta.companyId())).isEmpty();
        assertThat(keyRepository.findWithConnection(PosConnectionKey.Direction.OUTBOUND, alta.outboundKeyId())).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM pos_connections WHERE store_id = ?",
                Integer.class, existing.storeId())).isZero();
        assertThat(settingRepository.findByStoreIdAndSettingKey(existing.storeId(), "pos_sync_enabled"))
                .hasValueSatisfying(s -> assertThat(s.getValue()).isEqualTo("false"));
    }

    private record Adoptable(long storeId, String slug, String name, String domain, java.time.Instant domainVerifiedAt,
                             long ownerId, String ownerEmail, String passwordHash, int tokenVersion) {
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

        String bodyWithDomain(String domain) {
            return body().replace("\"domain\": \"\"", "\"domain\": \"" + domain + "\"");
        }

        /** El alta del panel de dominios: los mismos datos, sin el bloque {@code pos}. */
        String bodyWithoutPos() {
            return """
                    {"slug": "%s", "domain": "", "storeName": "Tienda del POS", "adminName": "Dueño", "adminEmail": "%s"}"""
                    .formatted(slug, email);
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
