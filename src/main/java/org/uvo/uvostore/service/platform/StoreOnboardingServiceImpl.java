package org.uvo.uvostore.service.platform;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;
import org.uvo.uvostore.service.pos.PosScopes;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.entity.settings.Setting;
import org.uvo.uvostore.entity.settings.StoreSettings;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.tenant.enums.StoreStatus;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.repository.SettingRepository;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.repository.StoreSettingsRepository;
import org.uvo.uvostore.repository.UserRepository;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;
import org.uvo.uvostore.service.catalog.BusinessTemplateService;
import org.uvo.uvostore.service.outbox.OutboxService;
import org.uvo.uvostore.entity.pos.PosConnectionKey;
import org.uvo.uvostore.security.UvoHmac;
import org.uvo.uvostore.service.pos.PosConnectionKeyService;
import org.uvo.uvostore.service.pos.PosIntegrationPolicy;
import org.uvo.uvostore.service.security.AdminInvitationMailer;
import org.uvo.uvostore.service.url.StorePublicUrlResolver;

import java.time.Instant;
import java.util.HashSet;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

// Store onboarding is deliberately NOT self-service — see PlatformApiKeyAuthFilter. The operator
// team collects the client's nick/domain/admin credentials through whatever channel they use, and
// enters them here once; from that point on the client manages everything themselves through the
// normal admin panel (already fully built) under their own slug/domain.
//
// POS-6: the UvoPOS backend calls this too, when a company activates the e-commerce module, with the
// `pos` block — and then the same step creates the PosConnection with the secrets the POS generated.
// In both cases the owner is invited: nobody chooses someone else's password anymore.
//
// Adoption: with the `pos` block, a nick that belongs to an existing store with no POS connection is
// connected instead of rejected, provided adminEmail is its owner's — see adopt(). Without `pos`, a
// taken nick is still "Ese nick ya está en uso".
@Service
public class StoreOnboardingServiceImpl implements StoreOnboardingService {

    /** La clave de {@code settings} que lee y escribe {@code SettingsServiceImpl} para «Ajustes generales». */
    private static final String STORE_NAME_KEY = "store_name";

    /** La URL de la API del POS que muestra «Ajustes generales» ({@code SettingsServiceImpl}). */
    private static final String POS_API_URL_KEY = "pos_api_url";

    /**
     * POS-6. El primer entero del cerrojo de alta por empresa ({@code pg_advisory_xact_lock(int, int)}). La forma de
     * dos enteros es un espacio de claves aparte de la de un {@code bigint} que usan los jobs
     * ({@code AdvisoryLock}), así que no puede chocar con ellos.
     */
    static final int ONBOARDING_LOCK_CLASS = 7312;

    /** El {@code origin} de la fila {@code STORE_CREATE} de una adopción, junto a {@code OPERATOR} y {@code POS}. */
    static final String ORIGIN_POS_ADOPT = "POS_ADOPT";

    private static final Logger log = LoggerFactory.getLogger(StoreOnboardingServiceImpl.class);

    private final StoreRepository storeRepository;
    private final UserRepository userRepository;
    private final StoreOwnerRole storeOwnerRole;
    private final StoreSettingsRepository storeSettingsRepository;
    private final SettingRepository settingRepository;
    private final PosConnectionRepository posConnectionRepository;
    private final PosIntegrationPolicy posPolicy;
    private final PosConnectionKeyService posKeys;
    private final AdminInvitationMailer invitationMailer;
    private final OutboxService outboxService;
    private final JdbcTemplate jdbcTemplate;
    private final StorePublicUrlResolver publicUrls;
    private final AuditTrail auditTrail;
    private final BusinessTemplateService businessTemplateService;

    public StoreOnboardingServiceImpl(StoreRepository storeRepository, UserRepository userRepository,
                                      StoreOwnerRole storeOwnerRole,
                                      StoreSettingsRepository storeSettingsRepository,
                                      SettingRepository settingRepository,
                                      PosConnectionRepository posConnectionRepository,
                                      PosIntegrationPolicy posPolicy, PosConnectionKeyService posKeys,
                                      AdminInvitationMailer invitationMailer,
                                      OutboxService outboxService, JdbcTemplate jdbcTemplate,
                                      StorePublicUrlResolver publicUrls, AuditTrail auditTrail,
                                      BusinessTemplateService businessTemplateService) {
        this.storeRepository = storeRepository;
        this.userRepository = userRepository;
        this.storeOwnerRole = storeOwnerRole;
        this.storeSettingsRepository = storeSettingsRepository;
        this.settingRepository = settingRepository;
        this.posConnectionRepository = posConnectionRepository;
        this.posPolicy = posPolicy;
        this.posKeys = posKeys;
        this.invitationMailer = invitationMailer;
        this.outboxService = outboxService;
        this.jdbcTemplate = jdbcTemplate;
        this.publicUrls = publicUrls;
        this.auditTrail = auditTrail;
        this.businessTemplateService = businessTemplateService;
    }

    @Override
    @Transactional
    public StoreOnboardingResponse createStore(StoreOnboardingCommand command) {
        String slug = command.slug().toLowerCase().trim();
        StoreOnboardingCommand.PosLink pos = command.pos();
        if (pos != null) {
            requireUsablePosLink(pos);
            // POS-6. Idempotente por la empresa del POS, que es la clave natural: company_id es UNIQUE en
            // pos_connections. El cerrojo va antes de mirar, para que dos reintentos simultáneos no vean los dos
            // "no existe" y el segundo acabe en un 500 por la restricción única del nick.
            lockOnboardingOf(pos.companyId());
            Optional<PosConnection> existing = posConnectionRepository.findByCompanyId(pos.companyId());
            if (existing.isPresent()) {
                return replay(existing.get(), slug, command);
            }
            // Adopción: el nick es de una tienda que ya existe (creada desde el panel de dominios, sin POS). Solo por
            // el id, sin cargar la entidad: adopt la lee con su fila bloqueada, y una instancia ya cargada en la
            // sesión volvería de esa consulta sin refrescar (la trampa de F03).
            Optional<Long> taken = storeRepository.findIdBySlug(slug);
            if (taken.isPresent()) {
                return adopt(taken.get(), command);
            }
        }

        if (storeRepository.existsBySlug(slug)) {
            throw new BusinessException("Ese nick ya está en uso");
        }
        String domain = normalizeDomain(command.domain());
        if (domain != null && storeRepository.existsByDomain(domain)) {
            throw new BusinessException("Ese dominio ya está en uso");
        }

        Store store = new Store();
        store.setName(command.storeName());
        store.setSlug(slug);
        store.setDomain(domain);
        store.setStatus(StoreStatus.ACTIVE);
        store.setBusinessType(command.businessType());
        Store savedStore = storeRepository.save(store);

        User admin = new User();
        admin.setStore(savedStore);
        admin.setName(command.adminName());
        admin.setEmail(command.adminEmail());
        // POS-6. El dueño nace sin contraseña y con una invitación de un solo uso, como un administrador invitado
        // desde el panel (PROD-06): antes la elegía el operador, que la conocía para siempre. Mientras no la
        // acepte no puede entrar: adminLogin compara contra un hash nulo y el encoder responde que no.
        admin.setPassword(null);
        invitationMailer.issue(admin);
        admin.setActive(true);
        admin.setAdmin(true);
        admin.setRoles(new HashSet<>(Set.of(storeOwnerRole.create(savedStore))));
        User savedAdmin = userRepository.save(admin);

        savedStore.setOwnerUserId(savedAdmin.getId());
        storeRepository.save(savedStore);

        seedStoreName(savedStore);
        businessTemplateService.applyTo(savedStore);
        if (pos != null) {
            connect(savedStore, pos);
        }

        // PROD-18. Con la tienda nueva dicha explícitamente: el Host de esta llamada puede ser el de otra tienda.
        // Del bloque pos solo la empresa: ni el token, ni el secreto, ni la URL.
        auditTrail.record(AuditEntry.of(AuditAction.STORE_CREATE, AuditTargetType.STORE, savedStore.getId())
                .forStore(savedStore.getId())
                .details(AuditDiff.create()
                        .with("slug", slug)
                        .with("domain", domain)
                        .with("name", command.storeName())
                        .with("businessType", command.businessType())
                        .with("ownerUserId", savedAdmin.getId())
                        .with("ownerEmail", savedAdmin.getEmail())
                        .with("origin", pos != null ? "POS" : "OPERATOR")
                        .with("posCompanyId", pos != null ? pos.companyId() : null)));

        // IMP-06. El correo va al outbox en esta misma transacción: si el alta se deshace, no queda fila (ni un enlace
        // con un token que no existe), y si se confirma, sale aunque el proceso caiga justo después.
        outboxService.enqueueAdminInvitation(savedAdmin);
        return toResponse(savedStore, savedAdmin, true);
    }

    /**
     * POS-6. Lo que el bloque {@code pos} tiene que cumplir más allá de sus anotaciones, comprobado antes de escribir
     * nada.
     *
     * <p>La integración tiene que estar encendida en la plataforma: con {@code POS_ENABLED=false},
     * {@code /api/sync/**} responde 404, así que la tienda quedaría creada y el POS no podría cargarle el catálogo
     * — un alta a medias. Y las dos llaves (IMP-08) tienen que servir: distintas, y secretos de máquina.
     *
     * <p>Ningún mensaje repite el token: vuelve en la respuesta.
     */
    private void requireUsablePosLink(StoreOnboardingCommand.PosLink pos) {
        if (!posPolicy.isEnabled()) {
            throw new BusinessException("La integración con UvoPOS está apagada en esta plataforma (POS_ENABLED): "
                    + "sin ella el POS no podría cargar el catálogo de la tienda.");
        }
        // IMP-08. Las dos llaves (contrato §2). El formato lo vuelve a comprobar PosConnectionKeyService al
        // instalarlas; aquí se rechaza antes de crear nada, con el mismo criterio.
        if (!UvoHmac.isValidKeyId(pos.outboundKeyId()) || !UvoHmac.isValidKeyId(pos.inboundKeyId())) {
            throw new BusinessException("Los key_id solo pueden tener letras, números, punto, guion y guion bajo.");
        }
        if (pos.outboundKeyId().equals(pos.inboundKeyId())) {
            throw new BusinessException("Las llaves tienda→POS y POS→tienda deben ser distintas.");
        }
        if (!UvoHmac.isUsableSecret(pos.outboundSecret()) || !UvoHmac.isUsableSecret(pos.inboundSecret())) {
            throw new BusinessException("Cada secreto debe ser base64 de al menos " + UvoHmac.MIN_SECRET_BYTES
                    + " bytes.");
        }
        if (pos.outboundSecret().trim().equals(pos.inboundSecret().trim())) {
            throw new BusinessException("Las llaves tienda→POS y POS→tienda deben tener secretos distintos.");
        }
        // Contrato v2 §3.3. Una conexión no nace revocada, y la versión de contrato es 1 o 2.
        if (pos.state() == PosLinkState.REVOCADA) {
            throw new BusinessException("Una conexión no puede crearse revocada.");
        }
        if (pos.contract() != null && pos.contract() != 1 && pos.contract() != 2) {
            throw new BusinessException("La versión de contrato debe ser 1 o 2.");
        }
        PosScopes.normalize(pos.scopes());
    }

    /**
     * POS-6. Un cerrojo por empresa que dura lo que la transacción. Va por {@code JdbcTemplate}, que usa la misma
     * conexión que la transacción de JPA. La clave es el hash de la empresa: dos empresas con el mismo hash solo
     * se esperarían una a la otra, nunca se mezclarían.
     */
    private void lockOnboardingOf(Long companyId) {
        jdbcTemplate.query("select pg_advisory_xact_lock(?, ?)", (ResultSetExtractor<Void>) rs -> null,
                ONBOARDING_LOCK_CLASS, Long.hashCode(companyId));
    }

    /**
     * POS-6. La empresa ya tiene tienda: es un reintento del POS, y <b>no escribe nada</b>.
     *
     * <p>Si el reintento es el mismo alta (mismo nick, mismos secretos, mismo dueño), devuelve la tienda que ya
     * existe. Si algo de eso cambió, se rechaza en vez de actualizar. Actualizar los secretos parecería más
     * cómodo, pero un reintento atrasado de una activación anterior volvería a poner unos secretos que el POS ya
     * no tiene, y desde ese momento ninguna llamada autenticaría. Y tampoco revive ni le cambia las credenciales
     * a una conexión desactivada o a una tienda suspendida: devuelve la tienda con su estado
     * ({@code StoreOnboardingResponse.status}), y reactivarla es una llamada aparte y explícita (PROD-23,
     * {@code StoreLifecycleService}). Una tienda cerrada ya no tiene conexión, así que su empresa no llega aquí: es
     * un alta nueva.
     *
     * <p>Tampoco deja fila de auditoría (PROD-18): no cambia nada, y el alta original ya quedó registrada.
     */
    private StoreOnboardingResponse replay(PosConnection connection, String slug, StoreOnboardingCommand command) {
        StoreOnboardingCommand.PosLink pos = command.pos();
        Store store = connection.getStore();
        if (!store.getSlug().equals(slug)) {
            throw new BusinessException("La empresa " + pos.companyId() + " ya tiene la tienda " + store.getSlug() + ".");
        }
        User owner = store.getOwnerUserId() == null ? null : userRepository.findById(store.getOwnerUserId()).orElse(null);
        boolean sameAlta = owner != null
                && owner.getEmail().equalsIgnoreCase(command.adminEmail().trim())
                && posKeys.matchesCurrent(connection, pos.outboundKeyId(), pos.outboundSecret(),
                pos.inboundKeyId(), pos.inboundSecret());
        if (!sameAlta) {
            throw new BusinessException("La empresa " + pos.companyId() + " ya está conectada con otras credenciales.");
        }
        return toResponse(store, owner, false);
    }

    /**
     * Conecta al POS una tienda que ya existía sin él: la que se creó desde el panel de dominios y cuya empresa activa
     * después la tienda web desde UvoPOS. El alta con {@code pos} llega con el nick de esa tienda, y en vez de
     * rechazarlo («Ese nick ya está en uso») la conecta, si quien la pide demuestra tener derecho sobre ella.
     *
     * <p><b>La prueba es el correo del dueño</b> ({@code stores.owner_user_id}): el {@code adminEmail} del alta tiene
     * que ser el suyo, sin distinguir mayúsculas. Es una decisión del responsable de la plataforma; no se relaja. Se
     * comprueba <b>antes</b> de decir nada más de la tienda, para que una empresa sin derecho sobre ella no se entere
     * de si ya está conectada a otra. El dueño además tiene que estar activo y ser de esta tienda: una cuenta
     * desactivada no prueba nada (puede ser justo la que se quiso dejar fuera), y su acceso se recupera aparte
     * ({@code POST /api/platform/stores/{id}/owner/access-recovery}).
     *
     * <p>Las condiciones, en orden: la tienda no está cerrada; el correo es el del dueño activo; la tienda no tiene
     * ninguna conexión con el POS (activa o no, de cualquier empresa: una conexión que ya existe se maneja por
     * {@code PUT …/pos-connection} y {@code POST …/pos-keys}, nunca reemplazándola aquí); y el dominio del alta viene
     * vacío o es el de la tienda. Una tienda suspendida se conecta igual y sigue suspendida: la respuesta lo dice, como
     * en {@link #replay}, y reactivarla es otra llamada.
     *
     * <p><b>Solo conecta.</b> No toca el nombre, el dominio ni su verificación, el dueño ni su contraseña, la plantilla
     * de negocio ni el catálogo, y no emite invitación: el dueño ya tiene su cuenta. Con el catálogo que la tienda ya
     * tenga, el POS empareja por el asistente de vinculación ({@code /api/sync/v2/catalog} y {@code /links}).
     *
     * <p><b>Concurrencia.</b> El cerrojo de {@link #createStore} es por empresa: dos empresas distintas adoptando la
     * misma tienda a la vez no se esperarían, verían las dos «sin conexión» y la tienda quedaría con dos
     * ({@code pos_connections.store_id} no es único). Por eso la tienda se lee con su fila bloqueada
     * ({@link StoreRepository#findLockedById}): la segunda espera a la primera y ve su conexión. El orden de los
     * cerrojos es siempre empresa → tienda, y nada toma el de una empresa teniendo el de una tienda.
     *
     * <p>Un reintento de AlfozAPI después de adoptar entra por {@link #replay}: la empresa ya tiene conexión, y se
     * compara el nick, el correo del dueño y las llaves. No escribe nada ni deja otra fila de auditoría.
     */
    private StoreOnboardingResponse adopt(Long storeId, StoreOnboardingCommand command) {
        StoreOnboardingCommand.PosLink pos = command.pos();
        Store store = storeRepository.findLockedById(storeId)
                // Solo si se purgó entre las dos lecturas: el nick deja de existir, y el POS reintenta.
                .orElseThrow(() -> new BusinessException("La tienda " + command.slug().trim() + " ya no existe."));
        String slug = store.getSlug();

        if (store.isClosed()) {
            // El mismo mensaje que las demás operaciones de plataforma sobre una tienda cerrada.
            rejectAdoption(store, pos, "CLOSED");
            requireNotClosed(store);
        }
        User owner = ownerOf(store);
        String requested = command.adminEmail() == null ? "" : command.adminEmail().trim();
        if (owner == null || owner.getEmail() == null || !owner.getEmail().trim().equalsIgnoreCase(requested)) {
            // El mensaje no repite ningún correo: ni el que llegó ni, sobre todo, el del dueño.
            throw rejectAdoption(store, pos, owner == null ? "NO_OWNER" : "OWNER_EMAIL_MISMATCH",
                    "El correo del administrador no es el del dueño de la tienda " + slug + ".");
        }
        if (!owner.isActive()) {
            throw rejectAdoption(store, pos, "OWNER_INACTIVE",
                    "El dueño de la tienda " + slug + " está desactivado: recupera su acceso antes de conectarla.");
        }
        if (posConnectionRepository.existsByStoreId(store.getId())) {
            throw rejectAdoption(store, pos, "ALREADY_CONNECTED",
                    "La tienda " + slug + " ya está conectada a otra empresa del POS.");
        }
        String domain = normalizeDomain(command.domain());
        if (domain != null && !domain.equals(normalizeDomain(store.getDomain()))) {
            throw rejectAdoption(store, pos, "DOMAIN_MISMATCH",
                    "La tienda " + slug + " usa otro dominio; deja el dominio vacío para conectarla.");
        }

        String previousSync = settingRepository
                .findByStoreIdAndSettingKey(store.getId(), PosIntegrationPolicy.STORE_SETTING_KEY)
                .map(Setting::getValue).orElse(null);
        connect(store, pos);

        // PROD-18. La misma acción que el alta (STORE_CREATE no necesita migración: su CHECK ya la admite), con el
        // origen que la distingue. Del bloque pos, la empresa y el contrato: ni llaves, ni secretos, ni la URL.
        auditTrail.record(AuditEntry.of(AuditAction.STORE_CREATE, AuditTargetType.STORE, store.getId())
                .forStore(store.getId())
                .details(AuditDiff.create()
                        .with("slug", slug)
                        .with("origin", ORIGIN_POS_ADOPT)
                        .with("ownerUserId", owner.getId())
                        .with("storeStatus", store.getStatus())
                        .with("posCompanyId", pos.companyId())
                        .with("posContract", pos.contract())
                        .value("posSyncEnabled", previousSync, "true")));
        log.info("Tienda {} (id {}) conectada a la empresa {} del POS por adopción; estado {}",
                slug, store.getId(), pos.companyId(), store.getStatus());
        return toResponse(store, owner, false);
    }

    /**
     * El dueño de la tienda, solo si es una cuenta de esa misma tienda. {@code owner_user_id} no tiene clave foránea
     * que lo ate a la tienda, así que se comprueba en vez de suponerlo.
     */
    private User ownerOf(Store store) {
        if (store.getOwnerUserId() == null) {
            return null;
        }
        return userRepository.findById(store.getOwnerUserId())
                .filter(user -> user.getStore() != null && store.getId().equals(user.getStore().getId()))
                .orElse(null);
    }

    /**
     * Un rechazo de adopción deja una línea {@code WARN} con un código fijo, sin correos ni secretos: varios
     * {@code OWNER_EMAIL_MISMATCH} seguidos sobre una tienda son alguien probando correos. No queda en la auditoría,
     * que va en la transacción del alta y se deshace con el rechazo.
     */
    private static BusinessException rejectAdoption(Store store, StoreOnboardingCommand.PosLink pos, String reason,
                                             String message) {
        rejectAdoption(store, pos, reason);
        return new BusinessException(message);
    }

    private static void rejectAdoption(Store store, StoreOnboardingCommand.PosLink pos, String reason) {
        log.warn("Adopción de la tienda {} (id {}) por la empresa {} del POS rechazada: {}",
                store.getSlug(), store.getId(), pos.companyId(), reason);
    }

    /**
     * POS-6. La conexión con el POS, con los secretos que generó el POS (los cifra {@code EncryptedStringConverter}
     * al guardar), y los dos ajustes que la hacen operativa: {@code pos_sync_enabled}, sin el cual
     * {@code PosIntegrationPolicy} trata la tienda como apagada, y {@code pos_api_url}, que muestra el panel.
     *
     * <p>Los dos ajustes se crean o se actualizan, no se insertan a ciegas: una tienda adoptada ya puede tenerlos
     * ({@code SettingsServiceImpl} los escribe en cada guardado de «Ajustes generales», con
     * {@code pos_sync_enabled=false}), y {@code settings} es {@code UNIQUE (store_id, key)}.
     */
    private void connect(Store store, StoreOnboardingCommand.PosLink pos) {
        PosConnection connection = new PosConnection();
        connection.setStore(store);
        connection.setCompanyId(pos.companyId());
        connection.setCompanyName(pos.companyName());
        connection.setApiUrl(pos.apiUrl());
        connection.setActive(true);
        connection.setConnectedAt(Instant.now());
        // Contrato v2 §3.3. El estado con que AlfozAPI la crea (VINCULANDO). El alta no lleva seq: el primer
        // PUT …/pos-connection trae uno mayor que 0 y se aplica.
        connection.setLinkState(pos.state());
        connection.setContract(pos.contract() == null ? null : pos.contract().shortValue());
        connection.setScopes(PosScopes.normalize(pos.scopes()));
        if (pos.state() != null) {
            connection.setStateChangedAt(connection.getConnectedAt());
        }
        PosConnection saved = posConnectionRepository.save(connection);
        posKeys.install(saved, PosConnectionKey.Direction.OUTBOUND, pos.outboundKeyId(), pos.outboundSecret());
        posKeys.install(saved, PosConnectionKey.Direction.INBOUND, pos.inboundKeyId(), pos.inboundSecret());

        putSetting(store, PosIntegrationPolicy.STORE_SETTING_KEY, "true");
        putSetting(store, POS_API_URL_KEY, pos.apiUrl());
    }

    @Override
    @Transactional
    public StoreOnboardingResponse updateDomain(Long storeId, String domain) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new NoSuchElementException("Store " + storeId + " not found"));
        requireNotClosed(store);

        String normalized = normalizeDomain(domain);
        if (normalized != null && !normalized.equals(store.getDomain()) && storeRepository.existsByDomain(normalized)) {
            throw new BusinessException("Ese dominio ya está en uso");
        }

        // PROD-04. Un dominio distinto es un dominio sin comprobar: si la verificación se heredara, el
        // primer correo saldría con un enlace a un dominio cuyo DNS puede no apuntar aquí todavía. Volver
        // al subdominio de plataforma mientras tanto es el estado seguro, y funciona siempre.
        String previous = store.getDomain();
        boolean wasVerified = store.getDomainVerifiedAt() != null;
        if (!java.util.Objects.equals(normalized, store.getDomain())) {
            store.setDomainVerifiedAt(null);
        }
        store.setDomain(normalized);
        Store saved = storeRepository.save(store);
        AuditDiff diff = AuditDiff.create().value("domain", previous, normalized);
        if (diff.hasChanges()) {
            auditTrail.record(AuditEntry.of(AuditAction.STORE_DOMAIN_UPDATE, AuditTargetType.STORE, saved.getId())
                    .forStore(saved.getId())
                    .details(diff.with("verificationCleared", wasVerified)));
        }
        User admin = saved.getOwnerUserId() == null ? null : userRepository.findById(saved.getOwnerUserId()).orElse(null);
        return toResponse(saved, admin, false);
    }

    /**
     * Quitar el dominio es cambiarlo a ninguno: la misma auditoría ({@code STORE_DOMAIN_UPDATE} con el dominio a
     * {@code null} y si tenía verificación), la verificación queda en {@code NULL} y una tienda cerrada sigue siendo
     * un 400. Por qué existe aparte del PUT: {@code UpdateStoreDomainRequest} exige un dominio, y así tiene que
     * seguir para que un PUT con el cuerpo mal armado no deje una tienda sin dominio por accidente.
     */
    @Override
    @Transactional
    public StoreOnboardingResponse clearDomain(Long storeId) {
        return updateDomain(storeId, null);
    }

    /**
     * PROD-04. Deja constancia de que el dominio propio de la tienda ya apunta aquí, que es lo que habilita
     * su uso en los enlaces que salen (correos, retornos de pasarela, webhooks).
     *
     * <p><b>No sondea DNS ni pide el certificado</b>: registra la comprobación que hizo el operador. Hacerlo
     * desde aquí exigiría salir a la red desde la petición y aún así no diría gran cosa —la resolución
     * depende de desde dónde se pregunte, y el proxy inverso todavía no existe (PROD-03)—. Automatizarlo
     * cuando haya staging es una mejora, no un requisito: lo que hacía falta era que existiera el estado.
     *
     * @param verified false deshace la verificación, para cuando un dominio deja de funcionar y hay que
     *        devolver los enlaces al subdominio sin perder el dominio configurado.
     */
    @Override
    @Transactional
    public StoreOnboardingResponse setDomainVerified(Long storeId, boolean verified) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new NoSuchElementException("Store " + storeId + " not found"));
        requireNotClosed(store);
        if (verified && (store.getDomain() == null || store.getDomain().isBlank())) {
            throw new BusinessException("Esta tienda no tiene dominio propio que verificar");
        }
        boolean wasVerified = store.getDomainVerifiedAt() != null;
        store.setDomainVerifiedAt(verified ? Instant.now() : null);
        Store saved = storeRepository.save(store);
        AuditDiff diff = AuditDiff.create().value("verified", wasVerified, verified);
        if (diff.hasChanges()) {
            auditTrail.record(AuditEntry.of(AuditAction.STORE_DOMAIN_VERIFY, AuditTargetType.STORE, saved.getId())
                    .forStore(saved.getId())
                    .details(diff.with("domain", saved.getDomain())));
        }
        User admin = saved.getOwnerUserId() == null ? null : userRepository.findById(saved.getOwnerUserId()).orElse(null);
        return toResponse(saved, admin, false);
    }

    /** PROD-23. El dominio de una tienda cerrada se liberó al cerrarla, y no vuelve. */
    private static void requireNotClosed(Store store) {
        if (store.isClosed()) {
            throw new BusinessException("La tienda está cerrada");
        }
    }

    /**
     * PROD-24a. El nombre que el operador escribió en el alta, en los dos sitios donde la tienda se presenta.
     *
     * <p>Hay dos, y los dos arrancaban en «UvoStore»: {@code store_settings.store_name} (la identidad que
     * dibuja el storefront en el encabezado, el pie y las páginas legales, y que edita «Apariencia») y la
     * clave {@code store_name} de {@code settings} (la que muestra «Ajustes generales»). Una tienda recién
     * creada se presentaba con el nombre de la plataforma hasta que su dueño se fijaba en cambiarlo, y la
     * lista de tiendas y los correos ({@code Store.name}) decían otra cosa: el nombre del alta.
     *
     * <p><b>No pasa por {@code StoreSettingsService} ni {@code SettingsService}</b>: los dos leen la tienda
     * de {@code TenantContext}, que aquí no existe todavía —la ruta de plataforma es justo la que crea la
     * tienda—. Por eso se escriben las filas directamente con las tablas de cada uno. La fila de
     * {@code store_settings} se crea con el resto de sus valores por defecto, los mismos que le daría
     * {@code StoreSettingsServiceImpl.currentOrCreate()} la primera vez que alguien la pidiera.
     *
     * <p>Solo es el valor <b>inicial</b>: el dueño lo cambia después desde el panel y ese cambio manda.
     * Tampoco corrige las tiendas que ya existían con «UvoStore».
     */
    private void seedStoreName(Store store) {
        StoreSettings branding = new StoreSettings();
        branding.setStore(store);
        branding.setStoreName(store.getName());
        storeSettingsRepository.save(branding);

        seedSetting(store, STORE_NAME_KEY, store.getName());
    }

    /** Una fila de {@code settings} de una tienda recién creada, sin pasar por {@code TenantContext}. */
    private void seedSetting(Store store, String key, String value) {
        Setting setting = new Setting();
        setting.setStore(store);
        setting.setSettingKey(key);
        setting.setValue(value);
        settingRepository.save(setting);
    }

    /** Una fila de {@code settings} creada o, si la tienda ya la tenía, con el valor nuevo. */
    private void putSetting(Store store, String key, String value) {
        Setting setting = settingRepository.findByStoreIdAndSettingKey(store.getId(), key).orElseGet(() -> {
            Setting created = new Setting();
            created.setStore(store);
            created.setSettingKey(key);
            return created;
        });
        setting.setValue(value);
        settingRepository.save(setting);
    }

    private String normalizeDomain(String domain) {
        return domain == null || domain.isBlank() ? null : domain.toLowerCase().trim();
    }

    private StoreOnboardingResponse toResponse(Store store, User admin, boolean created) {
        return new StoreOnboardingResponse(
                store.getId(), store.getName(), store.getSlug(), store.getDomain(),
                admin == null ? null : admin.getId(), admin == null ? null : admin.getEmail(),
                store.getDomainVerifiedAt(),
                publicUrls.storefrontOrigin(store),
                publicUrls.storefrontUrl(store, "/admin/login"),
                created,
                store.getStatus(),
                store.getBusinessType()
        );
    }
}
