package org.uvo.uvostore.service.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.config.LogContext;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxStatus;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.pos.PosCatalogCommand;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.ProductSyncMapping;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;
import org.uvo.uvostore.entity.pos.enums.SyncStatus;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.repository.PosCatalogCommandRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductSyncMappingRepository;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.service.catalog.PosOwnedField;
import tools.jackson.databind.json.JsonMapper;

/**
 * F4 (S2, S3; contrato v2 §6, plan §3.2). La edición desde el panel de los campos que son del POS.
 *
 * <p>Con una conexión v2 {@code ACTIVA} que tiene el permiso {@code catalog:write}, y una persona con
 * {@code pos_catalog.manage}, el nombre, el SKU y el precio de un producto simple vinculado dejan de estar bloqueados
 * (POS-2): el panel los edita y la tienda los manda a AlfozAPI como {@code PATCH products/{id}} con la versión que vio
 * el administrador. <b>La tienda no los escribe hasta que el POS los confirma</b>: la vitrina sigue mostrando el último
 * valor confirmado, y el estado que devuelve AlfozAPI entra por el mismo camino que un aviso {@code product.state}.
 *
 * <p>Un {@code 409 VERSION_CONFLICT} se funde por campo: lo que el POS no tocó desde que se abrió el formulario se
 * reenvía solo sobre la versión nueva; un campo que el POS cambió a otro valor queda en {@code CONFLICT} y lo resuelve
 * una persona («Tu cambio» o «Cambio del POS»). Nunca se elige en silencio.
 *
 * <p>Mientras un producto tiene un comando pendiente o en conflicto, no se acepta otra edición de esos campos: la
 * segunda se haría sobre una versión que ya no es la que vio nadie.
 */
@Service
public class PosCatalogCommandService {

    private static final Logger log = LoggerFactory.getLogger(PosCatalogCommandService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** El permiso de la persona (S11). */
    public static final String PERMISSION = "pos_catalog.manage";
    /** El permiso de la conexión (contrato v2 §3.3). */
    static final String SCOPE = "catalog:write";
    /** Los campos del POS que el panel puede editar mediante comando, con su nombre en el contrato. */
    public static final Set<PosOwnedField> COMMANDABLE = EnumSet.of(PosOwnedField.NAME, PosOwnedField.SKU,
            PosOwnedField.PRICE, PosOwnedField.ACTIVE);
    static final String DEDUP_PREFIX = "poscmd:";
    /** S11. El permiso de la persona para ajustar el stock del POS. */
    public static final String STOCK_PERMISSION = "pos_stock.manage";
    static final String STOCK_SCOPE = "stock:adjust";
    static final Set<String> REASONS = Set.of("MERMA", "RECUENTO", "DEVOLUCION", "OTRO");

    /** F4. Qué puede mandar al POS esta persona en esta tienda, para el panel. */
    public record Capabilities(boolean createProducts, boolean createCategories, boolean adjustStock) {
    }

    /** El producto, su vínculo y su conexión, cuando sus campos del POS se editan mediante comando. */
    public record Target(ProductSyncMapping mapping, PosConnection connection) {
    }

    private final PosCatalogCommandRepository commands;
    private final ProductSyncMappingRepository mappings;
    private final ProductRepository products;
    private final OutboxMessageRepository outbox;
    private final PosCatalogStateService stateService;
    private final AuditTrail auditTrail;
    private final org.uvo.uvostore.repository.PosConnectionRepository connections;
    private final org.uvo.uvostore.repository.PosCategoryMappingRepository categoryMappings;
    private final org.uvo.uvostore.repository.CategoryRepository categories;
    private final PosInitialLoadService initialLoad;
    private final org.uvo.uvostore.repository.ProductVariationRepository variations;
    private final org.uvo.uvostore.repository.ProductVariationSyncMappingRepository variantMappings;

    public PosCatalogCommandService(PosCatalogCommandRepository commands, ProductSyncMappingRepository mappings,
                                    ProductRepository products, OutboxMessageRepository outbox,
                                    PosCatalogStateService stateService, AuditTrail auditTrail,
                                    org.uvo.uvostore.repository.PosConnectionRepository connections,
                                    org.uvo.uvostore.repository.PosCategoryMappingRepository categoryMappings,
                                    org.uvo.uvostore.repository.CategoryRepository categories,
                                    PosInitialLoadService initialLoad,
                                    org.uvo.uvostore.repository.ProductVariationRepository variations,
                                    org.uvo.uvostore.repository.ProductVariationSyncMappingRepository variantMappings) {
        this.variations = variations;
        this.variantMappings = variantMappings;
        this.commands = commands;
        this.mappings = mappings;
        this.products = products;
        this.outbox = outbox;
        this.stateService = stateService;
        this.auditTrail = auditTrail;
        this.connections = connections;
        this.categoryMappings = categoryMappings;
        this.categories = categories;
        this.initialLoad = initialLoad;
    }

    // ------------------------------------------------------------------------------------- quién puede

    /**
     * Si los campos del POS de este producto se editan mediante comando, y por qué vínculo. Vacío si es un producto con
     * variantes, si no está vinculado a un Producto del POS por una sola conexión, si la conexión no es v2 activa con
     * {@code catalog:write}, si el vínculo aún no tiene versión, o si la persona no tiene {@code pos_catalog.manage}.
     */
    public Optional<Target> target(Product product) {
        if (product.getId() == null || product.getProductType() != ProductType.SIMPLE || !currentUserMay()) {
            return Optional.empty();
        }
        return linkOf(product);
    }

    /**
     * F6. Si el POS decide la publicación de este producto: un vínculo activo con un Producto del POS por una conexión
     * v2 (contrato §4). Sin mirar el estado de la conexión ni a la persona: aunque esté en pausa o falte el permiso, la
     * tienda no la cambia por su cuenta, porque el próximo {@code product.state} o la conciliación la revertirían.
     */
    public boolean publicationOwnedByPos(Product product) {
        if (product.getId() == null) {
            return false;
        }
        Long storeId = product.getStore().getId();
        return mappings.findByProductIdIn(List.of(product.getId())).stream()
                .filter(m -> m.getSyncStatus() == SyncStatus.ACTIVE && m.getExternalId() != null)
                .map(m -> connectionFor(storeId, m.getCompanyId()))
                .anyMatch(c -> c != null && PosClient.isV2(c));
    }

    /** Lo mismo sin mirar a la persona: para decidir qué muestra el panel a quien no tiene el permiso. */
    Optional<Target> linkOf(Product product) {
        return linkOf(product, SCOPE);
    }

    Optional<Target> linkOf(Product product, String scope) {
        List<ProductSyncMapping> active = mappings.findByProductIdIn(List.of(product.getId())).stream()
                .filter(m -> m.getSyncStatus() == SyncStatus.ACTIVE && m.getExternalId() != null)
                .toList();
        if (active.size() != 1) {
            return Optional.empty();
        }
        ProductSyncMapping mapping = active.getFirst();
        // Por la empresa del vínculo, no por product_sync_mapping.connection_id: ni la carga v1, ni el asistente ni el
        // alta de variantes lo escriben.
        PosConnection connection = connectionFor(product.getStore().getId(), mapping.getCompanyId());
        if (connection == null || !connection.isActive() || connection.getLinkState() != PosLinkState.ACTIVA
                || !PosScopes.read(connection.getScopes()).contains(scope) || mapping.getCatalogVersion() == null) {
            return Optional.empty();
        }
        return Optional.of(new Target(mapping, connection));
    }

    public static boolean currentUserMay() {
        return currentUserMay(PERMISSION);
    }

    public static boolean currentUserMay(String permission) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return false;
        }
        for (GrantedAuthority authority : auth.getAuthorities()) {
            if (permission.equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    /** La conexión v2 activa de la tienda con {@code scope}, si hay exactamente una. */
    Optional<PosConnection> activeConnection(Long storeId, String scope) {
        List<PosConnection> found = connections.findActiveByStoreId(storeId).stream()
                .filter(c -> c.getLinkState() == PosLinkState.ACTIVA)
                .filter(c -> PosScopes.read(c.getScopes()).contains(scope))
                .toList();
        return found.size() == 1 ? Optional.of(found.getFirst()) : Optional.empty();
    }

    @Transactional(readOnly = true)
    public Capabilities capabilities() {
        Long storeId = TenantContext.requireStoreId();
        boolean create = currentUserMay() && activeConnection(storeId, SCOPE).isPresent();
        boolean stock = currentUserMay(STOCK_PERMISSION) && activeConnection(storeId, STOCK_SCOPE).isPresent();
        return new Capabilities(create, create, stock);
    }

    /** S4. Si este producto de la tienda se puede crear en el POS: simple, vigente y sin vínculo. */
    public boolean canPublish(Product product) {
        return product.getProductType() == ProductType.SIMPLE && !product.isDiscontinued()
                && mappings.findByProductIdIn(List.of(product.getId())).stream()
                .noneMatch(m -> m.getSyncStatus() == SyncStatus.ACTIVE)
                && currentUserMay() && activeConnection(product.getStore().getId(), SCOPE).isPresent();
    }

    /** S6. Si el stock de este producto se ajusta en el POS desde el panel. */
    public boolean canAdjustStock(Product product) {
        return product.getProductType() == ProductType.SIMPLE && currentUserMay(STOCK_PERMISSION)
                && linkOf(product, STOCK_SCOPE).filter(t -> t.mapping().isSyncStock()).isPresent();
    }

    // ------------------------------------------------------------------------------------- pedir una edición

    /**
     * Lo que pide el panel sobre los campos {@code commandable}: si cambió alguno, deja un comando {@code PENDING} y su
     * fila del outbox en la transacción de la edición. Lo envía {@link PosCatalogCommandSender} al terminar la
     * petición, o el despachador.
     *
     * @param name, sku, price, active lo que llegó del formulario ({@code null} = no llegó). {@code active} viaja como
     *        {@code published}: es si la tienda lo muestra (F6).
     * @return el comando creado, o vacío si no cambió nada del POS
     */
    @Transactional
    public Optional<PosCatalogCommand> requestEdit(Target target, Product product, Set<PosOwnedField> commandable,
                                                   String name, String sku, BigDecimal price, Boolean active) {
        Map<String, Object> changes = new LinkedHashMap<>();
        if (commandable.contains(PosOwnedField.NAME) && differs(name, product.getName())) {
            changes.put("name", name.trim());
        }
        if (commandable.contains(PosOwnedField.SKU) && differs(sku, product.getSku())) {
            changes.put("sku", sku.trim());
        }
        if (commandable.contains(PosOwnedField.PRICE) && price != null
                && (product.getPrice() == null || price.compareTo(product.getPrice()) != 0)) {
            if (price.signum() < 0 || price.stripTrailingZeros().scale() > 0) {
                throw new BusinessException("El precio que se envía a UvoPOS tiene que ser un entero en pesos.");
            }
            changes.put("price", price.longValueExact());
        }
        if (commandable.contains(PosOwnedField.ACTIVE) && active != null && active != product.isActive()) {
            changes.put("published", active);
        }
        if (changes.isEmpty()) {
            return Optional.empty();
        }
        requireNoOpenCommand(product.getId());
        // Un rechazo anterior queda atrás: esta edición es la respuesta de la persona.
        for (PosCatalogCommand rejected : commands.findByProductIdAndStatusInOrderByIdDesc(product.getId(),
                List.of(PosCatalogCommand.Status.REJECTED))) {
            close(rejected, PosCatalogCommand.Status.DISCARDED);
        }
        PosCatalogCommand command = enqueueEdit(target, product, target.mapping().getCatalogVersion(),
                currentValues(product), changes, actorEmail());
        if (changes.containsKey("price")) {
            auditTrail.record(AuditEntry.of(AuditAction.PRODUCT_PRICE_UPDATE, AuditTargetType.PRODUCT, product.getId())
                    .details(AuditDiff.create().value("price", product.getPrice(), price)
                            .with("sku", product.getSku()).with("posCommand", command.getCommandId())));
        }
        return Optional.of(command);
    }

    private void requireNoOpenCommand(Long productId) {
        boolean open = !commands.findByProductIdAndStatusInOrderByIdDesc(productId,
                List.of(PosCatalogCommand.Status.PENDING, PosCatalogCommand.Status.CONFLICT)).isEmpty();
        if (open) {
            throw new BusinessException("Este producto tiene un cambio esperando a UvoPOS. Espera la confirmación o "
                    + "resuelve el conflicto antes de volver a cambiar el nombre, el SKU, el precio o la publicación.");
        }
    }

    private PosCatalogCommand enqueueEdit(Target target, Product product, Long baseVersion,
                                          Map<String, Object> baseValues, Map<String, Object> changes,
                                          String actorEmail) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("base_version", baseVersion);
        body.putAll(changes);
        PosCatalogCommand command = enqueue(PosCatalogCommand.Kind.PRODUCT_EDIT, target.mapping().getCompanyId(),
                target.mapping().getExternalId(), product, null, baseVersion, baseValues, changes, body, actorEmail);
        log.info("Comando de catálogo {} encolado: producto {} (POS {}) campos {} sobre la versión {}",
                command.getCommandId(), product.getId(), target.mapping().getExternalId(), changes.keySet(), baseVersion);
        return command;
    }

    /** La fila del comando y la del outbox, con el cuerpo fijo: {@code command_id} y {@code actor} más {@code fields}. */
    private PosCatalogCommand enqueue(PosCatalogCommand.Kind kind, Long companyId, Long externalId, Product product,
                                      org.uvo.uvostore.entity.catalog.Category category, Long baseVersion,
                                      Map<String, Object> baseValues, Map<String, Object> changes,
                                      Map<String, Object> fields, String actorEmail) {
        org.uvo.uvostore.entity.tenant.Store store = product != null ? product.getStore() : category.getStore();
        PosCatalogCommand command = new PosCatalogCommand();
        command.setKind(kind);
        command.setProduct(product);
        command.setCategory(category);
        command.setCompanyId(companyId);
        command.setExternalId(externalId);
        command.setCommandId(UUID.randomUUID().toString());
        command.setBaseVersion(baseVersion);
        command.setBaseValues(baseValues);
        command.setChanges(changes);
        command.setActorEmail(actorEmail);
        commands.save(command);

        Map<String, Object> actor = new LinkedHashMap<>();
        actor.put("store", store.getSlug());
        if (actorEmail != null) {
            actor.put("email", actorEmail);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("command_id", command.getCommandId());
        body.put("actor", actor);
        body.putAll(fields);
        Instant now = Instant.now();
        outbox.save(OutboxMessage.builder()
                .store(store)
                .type(OutboxType.POS_CATALOG_COMMAND)
                .companyId(companyId)
                .dedupKey(DEDUP_PREFIX + command.getCommandId())
                .payload(JSON.writeValueAsString(body))
                .status(OutboxStatus.PENDING)
                .attempts(0)
                .nextAttemptAt(now)
                .createdAt(now)
                .updatedAt(now)
                .requestId(LogContext.requestId())
                .build());
        return command;
    }

    /** Método y ruta del comando, relativa a la base v2 (contrato §6 y §7). */
    public static String[] route(PosCatalogCommand command) {
        return switch (command.getKind()) {
            case PRODUCT_EDIT -> new String[]{"PATCH", "products/" + command.getExternalId()};
            case PRODUCT_CREATE -> new String[]{"POST", "products"};
            case STOCK_ADJUST -> new String[]{"POST", "stock/adjustments"};
            case CATEGORY_CREATE -> new String[]{"POST", "categories"};
            case CATEGORY_EDIT -> new String[]{"PATCH", "categories/" + command.getExternalId()};
            case PRODUCT_DISCONTINUE -> new String[]{"POST", "products/" + command.getExternalId() + "/discontinue"};
            case PRODUCT_REACTIVATE -> new String[]{"POST", "products/" + command.getExternalId() + "/reactivate"};
        };
    }

    // ------------------------------------------------------------------------------------- S6: ajustar stock

    /**
     * S6 (contrato v2 §7). Un movimiento de stock con motivo, en la bodega de despacho del POS. Nunca un saldo: la
     * tienda manda {@code delta} y el POS devuelve el {@code stock_web} resultante, que entra como un aviso. Un
     * {@code RECUENTO} lleva la versión del producto: si cambió después de contar, el POS lo rechaza.
     */
    @Transactional
    public PosCatalogCommand requestStockAdjustment(Long productId, Integer delta, String reason, String note) {
        Product product = ownedProduct(productId);
        if (product.getProductType() != ProductType.SIMPLE) {
            throw new BusinessException("El stock de un producto con variantes se ajusta en cada variante.");
        }
        Target target = linkOf(product, STOCK_SCOPE).filter(t -> t.mapping().isSyncStock())
                .orElseThrow(() -> new BusinessException("El stock de este producto no se ajusta desde la tienda: "
                        + "no está vinculado a UvoPOS, o la conexión no tiene el permiso de ajustar stock."));
        Map<String, Object> changes = stockChanges(delta, reason, note, product.getStock(), product.isManageStock());
        requireNoOpenCommand(productId);
        PosCatalogCommand command = enqueueAdjustment(product, null, target.mapping().getCompanyId(),
                target.mapping().getExternalId(), target.mapping().getCatalogVersion(), product.getStock(), changes);
        log.info("Ajuste de stock {} encolado: producto {} (POS {}) {} {}", command.getCommandId(), productId,
                target.mapping().getExternalId(), delta, reason);
        return command;
    }

    /** Valida un ajuste y arma sus cambios: {@code delta}, {@code reason} y la nota si hay. */
    private static Map<String, Object> stockChanges(Integer delta, String reason, String note, int stock,
                                                    boolean manageStock) {
        if (delta == null || delta == 0 || Math.abs(delta) > 1_000_000) {
            throw new BusinessException("El ajuste tiene que ser un número de unidades distinto de 0.");
        }
        if (reason == null || !REASONS.contains(reason)) {
            throw new BusinessException("Elige un motivo: merma, recuento, devolución u otro.");
        }
        String cleanNote = note == null || note.isBlank() ? null : note.trim();
        if (cleanNote != null && cleanNote.length() > 200) {
            throw new BusinessException("La nota no puede tener más de 200 caracteres.");
        }
        if ("OTRO".equals(reason) && cleanNote == null) {
            throw new BusinessException("Con el motivo «Otro», escribe una nota que lo explique.");
        }
        if (manageStock && stock + delta < 0) {
            throw new BusinessException("El ajuste dejaría el stock en negativo (hay " + stock + ").");
        }
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("delta", delta);
        changes.put("reason", reason);
        if (cleanNote != null) {
            changes.put("note", cleanNote);
        }
        return changes;
    }

    private PosCatalogCommand enqueueAdjustment(Product product, org.uvo.uvostore.entity.catalog.ProductVariation variation,
                                                Long companyId, Long externalId, Long version, int stock,
                                                Map<String, Object> changes) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("product_id", externalId);
        fields.putAll(changes);
        Long baseVersion = null;
        if ("RECUENTO".equals(changes.get("reason"))) {
            baseVersion = version;
            fields.put("base_version", baseVersion);
        }
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("stock", stock);
        PosCatalogCommand command = enqueue(PosCatalogCommand.Kind.STOCK_ADJUST, companyId, externalId, product, null,
                baseVersion, base, changes, fields, actorEmail());
        command.setVariation(variation);
        return command;
    }

    // ------------------------------------------------------------------------------------- baja y reactivación

    /**
     * Contrato v2 §6.4. «Eliminar» y «Restaurar» de un producto vinculado se piden también al POS. Sin vínculo, sin
     * conexión v2 o sin el permiso, no sale nada: el producto solo cambia en la tienda, como antes.
     */
    @Transactional
    public Optional<PosCatalogCommand> requestStatusChange(Product product, boolean discontinue) {
        Optional<Target> target = target(product);
        if (target.isEmpty()) {
            return Optional.empty();
        }
        PosCatalogCommand command = enqueue(discontinue ? PosCatalogCommand.Kind.PRODUCT_DISCONTINUE
                        : PosCatalogCommand.Kind.PRODUCT_REACTIVATE, target.get().mapping().getCompanyId(),
                target.get().mapping().getExternalId(), product, null, null, Map.of(), Map.of(), Map.of(),
                actorEmail());
        log.info("{} del producto {} (POS {}) encolada", discontinue ? "Baja" : "Reactivación", product.getId(),
                target.get().mapping().getExternalId());
        return Optional.of(command);
    }

    // ------------------------------------------------------------------------------------- variantes

    /** Una variante vinculada que se edita por comando: su vínculo, con versión, y la conexión v2 activa. */
    public record VariantTarget(org.uvo.uvostore.entity.catalog.ProductVariation variation,
                                org.uvo.uvostore.entity.pos.ProductVariationSyncMapping mapping,
                                PosConnection connection) {
    }

    Optional<VariantTarget> variantTarget(Product product, Long variationId, String scope) {
        if (product.getProductType() != ProductType.VARIABLE) {
            return Optional.empty();
        }
        return activeConnection(product.getStore().getId(), scope).flatMap(connection ->
                variantMappings.findByCompanyIdAndVariationId(connection.getCompanyId(), variationId)
                        .filter(m -> m.getVariation().getProduct().getId().equals(product.getId()))
                        .filter(m -> m.getPosVersion() != null)
                        .map(m -> new VariantTarget(m.getVariation(), m, connection)));
    }

    /** Para el panel: qué se puede hacer con cada variante desde aquí. */
    public record VariantCapabilities(boolean canEdit, boolean canAdjustStock) {
    }

    public VariantCapabilities variantCapabilities(Product product, Long variationId) {
        boolean edit = currentUserMay() && variantTarget(product, variationId, SCOPE).isPresent();
        boolean stock = currentUserMay(STOCK_PERMISSION)
                && variantTarget(product, variationId, STOCK_SCOPE).isPresent();
        return new VariantCapabilities(edit, stock);
    }

    /** Contrato v2 §6.3 sobre el Producto del POS de una variante: su SKU y su precio. */
    @Transactional
    public PosCatalogCommand requestVariantEdit(Long productId, Long variationId, String sku, BigDecimal price) {
        Product product = ownedProduct(productId);
        VariantTarget target = (currentUserMay() ? variantTarget(product, variationId, SCOPE) : Optional.<VariantTarget>empty())
                .orElseThrow(() -> new BusinessException("Esta variante no se edita desde la tienda: no está vinculada "
                        + "a UvoPOS, todavía no llega su primer estado, o te falta el permiso."));
        org.uvo.uvostore.entity.catalog.ProductVariation variation = target.variation();
        Map<String, Object> changes = new LinkedHashMap<>();
        String cleanSku = sku == null ? null : sku.trim();
        if (cleanSku != null && !cleanSku.isEmpty() && !cleanSku.equals(variation.getSku())) {
            if (variations.existsByStoreIdAndSku(product.getStore().getId(), cleanSku)
                    || products.findByStoreIdAndSku(product.getStore().getId(), cleanSku).isPresent()) {
                throw new BusinessException("El SKU «" + cleanSku + "» ya lo usa otro producto o variante de la tienda.");
            }
            changes.put("sku", cleanSku);
        }
        if (price != null && (variation.getPrice() == null || price.compareTo(variation.getPrice()) != 0)) {
            if (price.signum() < 0 || price.stripTrailingZeros().scale() > 0) {
                throw new BusinessException("El precio que se envía a UvoPOS tiene que ser un entero en pesos.");
            }
            changes.put("price", price.longValueExact());
        }
        if (changes.isEmpty()) {
            throw new BusinessException("No hay cambios que enviar.");
        }
        requireNoOpenCommand(productId);
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("sku", variation.getSku());
        base.put("price", variation.getPrice() == null ? null : variation.getPrice().longValue());
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("base_version", target.mapping().getPosVersion());
        fields.putAll(changes);
        PosCatalogCommand command = enqueue(PosCatalogCommand.Kind.PRODUCT_EDIT, target.mapping().getCompanyId(),
                target.mapping().getExternalVariantId(), product, null, target.mapping().getPosVersion(), base,
                changes, fields, actorEmail());
        command.setVariation(variation);
        log.info("Edición de variante {} encolada: variante {} (POS {}) campos {}", command.getCommandId(), variationId,
                target.mapping().getExternalVariantId(), changes.keySet());
        return command;
    }

    /** Contrato v2 §7 sobre el Producto del POS de una variante. */
    @Transactional
    public PosCatalogCommand requestVariantStockAdjustment(Long productId, Long variationId, Integer delta,
                                                           String reason, String note) {
        Product product = ownedProduct(productId);
        VariantTarget target = (currentUserMay(STOCK_PERMISSION) ? variantTarget(product, variationId, STOCK_SCOPE)
                : Optional.<VariantTarget>empty())
                .orElseThrow(() -> new BusinessException("El stock de esta variante no se ajusta desde la tienda."));
        org.uvo.uvostore.entity.catalog.ProductVariation variation = target.variation();
        Map<String, Object> changes = stockChanges(delta, reason, note, variation.getStock(), true);
        requireNoOpenCommand(productId);
        PosCatalogCommand command = enqueueAdjustment(product, variation, target.mapping().getCompanyId(),
                target.mapping().getExternalVariantId(), target.mapping().getPosVersion(), variation.getStock(), changes);
        log.info("Ajuste de stock {} encolado: variante {} (POS {}) {} {}", command.getCommandId(), variationId,
                target.mapping().getExternalVariantId(), delta, reason);
        return command;
    }

    // ------------------------------------------------------------------------------------- S4: crear en el POS

    /**
     * S4 (contrato v2 §6.2). Crear en el POS un producto simple de la tienda que no tiene vínculo, con
     * {@code client_ref = uvostore:<tienda>:product:<id>}. Su categoría va si ya tiene par en el POS; si no, el POS usa
     * la categoría por defecto de la conexión. El stock actual viaja como {@code initial_stock}, que pide además el
     * permiso de stock: sin él, el producto nacería en el POS con 0 y ese 0 volvería a la tienda.
     */
    @Transactional
    public PosCatalogCommand publishProduct(Long productId) {
        Product product = ownedProduct(productId);
        if (product.getProductType() != ProductType.SIMPLE) {
            throw new BusinessException("Solo un producto simple se crea en UvoPOS; las variantes se vinculan una a una.");
        }
        if (product.isDiscontinued()) {
            throw new BusinessException("Este producto está descontinuado.");
        }
        if (mappings.findByProductIdIn(List.of(productId)).stream().anyMatch(m -> m.getSyncStatus() == SyncStatus.ACTIVE)) {
            throw new BusinessException("Este producto ya está vinculado a UvoPOS.");
        }
        PosConnection connection = activeConnection(product.getStore().getId(), SCOPE)
                .orElseThrow(() -> new BusinessException("La tienda no tiene una conexión con UvoPOS que admita crear "
                        + "productos."));
        if (product.getSku() == null || product.getSku().isBlank()) {
            throw new BusinessException("Ponle un SKU al producto antes de crearlo en UvoPOS.");
        }
        BigDecimal price = product.getPrice();
        if (price == null || price.signum() < 0 || price.stripTrailingZeros().scale() > 0) {
            throw new BusinessException("El precio que se envía a UvoPOS tiene que ser un entero en pesos.");
        }
        requireNoOpenCommand(productId);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("client_ref", "uvostore:" + product.getStore().getId() + ":product:" + productId);
        fields.put("sku", product.getSku().trim());
        fields.put("name", product.getName());
        fields.put("price", price.longValueExact());
        fields.put("published", product.isActive());
        if (product.getCategory() != null) {
            categoryMappings.findByCompanyIdAndCategoryId(connection.getCompanyId(), product.getCategory().getId())
                    .ifPresent(m -> fields.put("category_id", m.getExternalId()));
        }
        if (product.isManageStock() && product.getStock() > 0) {
            if (!currentUserMay(STOCK_PERMISSION) || !PosScopes.read(connection.getScopes()).contains(STOCK_SCOPE)) {
                throw new BusinessException("Este producto tiene stock: crearlo en UvoPOS con su stock pide el permiso "
                        + "de ajustar el stock del POS, en tu rol y en la conexión.");
            }
            fields.put("initial_stock", product.getStock());
        }
        Map<String, Object> changes = new LinkedHashMap<>(fields);
        changes.remove("client_ref");
        PosCatalogCommand command = enqueue(PosCatalogCommand.Kind.PRODUCT_CREATE, connection.getCompanyId(), null,
                product, null, null, currentValues(product), changes, fields, actorEmail());
        log.info("Alta en el POS {} encolada: producto {} SKU {}", command.getCommandId(), productId, product.getSku());
        return command;
    }

    /** S4 (contrato v2 §6.5). Crear en el POS una categoría de la tienda sin par. */
    @Transactional
    public PosCatalogCommand publishCategory(Long categoryId) {
        org.uvo.uvostore.entity.catalog.Category category = categories.findById(categoryId)
                .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new java.util.NoSuchElementException("Category " + categoryId + " not found"));
        if (category.isDiscontinued()) {
            throw new BusinessException("Esta categoría está descontinuada.");
        }
        PosConnection connection = activeConnection(category.getStore().getId(), SCOPE)
                .orElseThrow(() -> new BusinessException("La tienda no tiene una conexión con UvoPOS que admita crear "
                        + "categorías."));
        if (categoryMappings.findByCompanyIdAndCategoryId(connection.getCompanyId(), categoryId).isPresent()) {
            throw new BusinessException("Esta categoría ya está vinculada a UvoPOS.");
        }
        boolean open = !commands.findByCategoryIdAndStatusInOrderByIdDesc(categoryId,
                List.of(PosCatalogCommand.Status.PENDING)).isEmpty();
        if (open) {
            throw new BusinessException("Esta categoría ya se está creando en UvoPOS.");
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("client_ref", "uvostore:" + category.getStore().getId() + ":category:" + categoryId);
        fields.put("name", category.getName());
        Map<String, Object> changes = Map.of("name", category.getName());
        PosCatalogCommand command = enqueue(PosCatalogCommand.Kind.CATEGORY_CREATE, connection.getCompanyId(), null,
                null, category, null, Map.of(), changes, fields, actorEmail());
        log.info("Alta de categoría en el POS {} encolada: categoría {}", command.getCommandId(), categoryId);
        return command;
    }

    /** El comando pendiente más reciente de una categoría, para el panel. */
    @Transactional(readOnly = true)
    public Optional<PosCatalogCommand> openCategoryCommand(Long categoryId) {
        return commands.findByCategoryIdAndStatusInOrderByIdDesc(categoryId, List.of(PosCatalogCommand.Status.PENDING,
                PosCatalogCommand.Status.REJECTED)).stream().findFirst();
    }

    /** Si la categoría ya tiene par en el POS de la conexión activa de su tienda. */
    @Transactional(readOnly = true)
    public boolean categoryLinked(Long categoryId) {
        return activeConnection(TenantContext.requireStoreId(), SCOPE)
                .flatMap(c -> categoryMappings.findByCompanyIdAndCategoryId(c.getCompanyId(), categoryId))
                .isPresent();
    }

    // ------------------------------------------------------------------------------------- categorías vinculadas

    /** El par en el POS de una categoría, si se edita por comando: con versión, conexión v2 activa y el permiso. */
    public Optional<org.uvo.uvostore.entity.pos.PosCategoryMapping> categoryCommandTarget(
            org.uvo.uvostore.entity.catalog.Category category) {
        if (!currentUserMay()) {
            return Optional.empty();
        }
        return activeConnection(category.getStore().getId(), SCOPE)
                .flatMap(c -> categoryMappings.findByCompanyIdAndCategoryId(c.getCompanyId(), category.getId()))
                .filter(m -> m.getCatalogVersion() != null);
    }

    /**
     * Contrato v2 §6.5. Cambiar el nombre o la visibilidad de una categoría vinculada se pide al POS; la tienda los
     * escribe cuando llega el estado confirmado. {@code active = false} es la baja de la categoría en el POS.
     *
     * @return el comando, o vacío si no había nada que cambiar en el POS
     */
    @Transactional
    public Optional<PosCatalogCommand> requestCategoryEdit(org.uvo.uvostore.entity.catalog.Category category,
                                                           org.uvo.uvostore.entity.pos.PosCategoryMapping mapping,
                                                           String name, Boolean active) {
        Map<String, Object> changes = new LinkedHashMap<>();
        if (name != null && !name.isBlank() && !name.trim().equals(category.getName())) {
            changes.put("name", name.trim());
        }
        if (active != null && active != category.isActive()) {
            changes.put("active", active);
        }
        if (changes.isEmpty()) {
            return Optional.empty();
        }
        if (!commands.findByCategoryIdAndStatusInOrderByIdDesc(category.getId(),
                List.of(PosCatalogCommand.Status.PENDING)).isEmpty()) {
            throw new BusinessException("Hay un cambio de esta categoría esperando a UvoPOS: espera su respuesta antes "
                    + "de cambiar el nombre o la visibilidad otra vez.");
        }
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("name", category.getName());
        base.put("active", category.isActive());
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("base_version", mapping.getCatalogVersion());
        fields.putAll(changes);
        PosCatalogCommand command = enqueue(PosCatalogCommand.Kind.CATEGORY_EDIT, mapping.getCompanyId(),
                mapping.getExternalId(), null, category, mapping.getCatalogVersion(), base, changes, fields,
                actorEmail());
        log.info("Cambio de categoría {} encolado: categoría {} (POS {}) campos {}", command.getCommandId(),
                category.getId(), mapping.getExternalId(), changes.keySet());
        return Optional.of(command);
    }

    /** La insignia de la lista de productos: vínculo con UvoPOS y el último comando abierto o rechazado. */
    public record ProductSyncStatus(Long productId, boolean linked, String commandKind, String commandStatus) {
    }

    @Transactional(readOnly = true)
    public List<ProductSyncStatus> syncStatus(Collection<Long> productIds) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        Long storeId = TenantContext.requireStoreId();
        List<Long> owned = products.findAllById(productIds).stream()
                .filter(p -> p.getStore().getId().equals(storeId)).map(Product::getId).toList();
        Set<Long> linked = new java.util.HashSet<>();
        mappings.findByProductIdIn(owned).stream().filter(m -> m.getSyncStatus() == SyncStatus.ACTIVE)
                .forEach(m -> linked.add(m.getProduct().getId()));
        Map<Long, PosCatalogCommand> latest = new java.util.HashMap<>();
        commands.findByProductIdInAndStatusInOrderByIdDesc(owned, List.of(PosCatalogCommand.Status.PENDING,
                        PosCatalogCommand.Status.CONFLICT, PosCatalogCommand.Status.REJECTED))
                .forEach(c -> latest.putIfAbsent(c.getProduct().getId(), c));
        return owned.stream().map(id -> {
            PosCatalogCommand c = latest.get(id);
            return new ProductSyncStatus(id, linked.contains(id), c == null ? null : c.getKind().name(),
                    c == null ? null : c.getStatus().name());
        }).toList();
    }

    private Product ownedProduct(Long productId) {
        return products.findById(productId)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new java.util.NoSuchElementException("Product " + productId + " not found"));
    }

    // ------------------------------------------------------------------------------------- la respuesta

    /** El POS lo aplicó: se toma su estado como si fuera un aviso {@code product.state}. */
    @Transactional
    public void onApplied(String commandId, Map<String, Object> data) {
        PosCatalogCommand command = commands.findByCommandId(commandId).orElse(null);
        if (command == null || command.getStatus() != PosCatalogCommand.Status.PENDING) {
            return;
        }
        Map<String, Object> state = map(data == null ? null : data.get("state"));
        switch (command.getKind()) {
            case PRODUCT_CREATE -> {
                if (state.get("product_id") != null) {
                    linkCreated(command, number(state.get("product_id")));
                    applyState(command, state);
                }
            }
            case CATEGORY_EDIT -> applyCategoryState(command, state);
            case CATEGORY_CREATE -> {
                if (state.get("category_id") != null) {
                    linkCategory(command, number(state.get("category_id")),
                            state.get("version") == null ? null : number(state.get("version")));
                }
            }
            default -> applyState(command, state);
        }
        close(command, PosCatalogCommand.Status.APPLIED);
        log.info("Comando de catálogo {} aplicado por el POS (versión {})", commandId, state.get("version"));
    }

    /** El POS lo rechazó: queda a la vista en el producto y en «Envíos fallidos». */
    @Transactional
    public void onRejected(String commandId, String error) {
        onRejected(commandId, null, Map.of(), error);
    }

    /**
     * Un rechazo. Dos de una creación no son un fracaso: {@code CLIENT_REF_EXISTS} (ya lo creó un intento anterior) y,
     * en una categoría, {@code CATEGORY_EXISTS} (ya hay una con ese nombre). La tienda se vincula al que ya existe.
     *
     * @return true si el rechazo terminó en un vínculo, para dar la fila del outbox por entregada
     */
    @Transactional
    public boolean onRejected(String commandId, String code, Map<String, Object> details, String error) {
        PosCatalogCommand command = commands.findByCommandId(commandId)
                .filter(c -> c.getStatus() == PosCatalogCommand.Status.PENDING).orElse(null);
        if (command == null) {
            return false;
        }
        Map<String, Object> found = details == null ? Map.of() : details;
        if (command.getKind() == PosCatalogCommand.Kind.PRODUCT_CREATE && "CLIENT_REF_EXISTS".equals(code)
                && found.get("product_id") != null) {
            linkCreated(command, number(found.get("product_id")));
            close(command, PosCatalogCommand.Status.APPLIED);
            return true;
        }
        if (command.getKind() == PosCatalogCommand.Kind.CATEGORY_CREATE
                && ("CLIENT_REF_EXISTS".equals(code) || "CATEGORY_EXISTS".equals(code))
                && found.get("category_id") != null) {
            linkCategory(command, number(found.get("category_id")), null);
            close(command, PosCatalogCommand.Status.APPLIED);
            return true;
        }
        command.setError(error);
        command.setStatus(PosCatalogCommand.Status.REJECTED);
        command.setResolvedAt(Instant.now());
        return false;
    }

    /** S4. El producto creado (o que ya existía) en el POS queda vinculado por su {@code client_ref}. */
    private void linkCreated(PosCatalogCommand command, long posProductId) {
        PosConnection connection = connectionOf(command);
        if (connection == null) {
            return;
        }
        Product product = command.getProduct();
        initialLoad.linkOwnProduct(connection, "uvostore:" + product.getStore().getId() + ":product:" + product.getId(),
                posProductId);
        command.setExternalId(posProductId);
    }

    /** S4. La categoría queda vinculada a su par del POS, salvo que ese par ya lo esté a otra. */
    private void linkCategory(PosCatalogCommand command, long posCategoryId, Long version) {
        command.setExternalId(posCategoryId);
        if (categoryMappings.findByCompanyIdAndExternalId(command.getCompanyId(), posCategoryId).isPresent()
                || categoryMappings.findByCompanyIdAndCategoryId(command.getCompanyId(),
                command.getCategory().getId()).isPresent()) {
            return;
        }
        org.uvo.uvostore.entity.pos.PosCategoryMapping mapping = new org.uvo.uvostore.entity.pos.PosCategoryMapping();
        mapping.setCompanyId(command.getCompanyId());
        mapping.setExternalId(posCategoryId);
        mapping.setCategory(command.getCategory());
        mapping.setCatalogVersion(version);
        categoryMappings.save(mapping);
    }

    /** El estado de una categoría que devolvió el POS, por el mismo camino que un {@code category.state}. */
    private void applyCategoryState(PosCatalogCommand command, Map<String, Object> state) {
        PosConnection connection = connectionOf(command);
        if (connection == null || state.get("category_id") == null || state.get("version") == null) {
            return;
        }
        stateService.applyCategory(connection, new PosCatalogStateService.CategoryState(number(state.get("category_id")),
                number(state.get("version")), text(state.get("name")), Boolean.TRUE.equals(state.get("active"))));
    }

    private PosConnection connectionOf(PosCatalogCommand command) {
        Long storeId = command.getProduct() != null ? command.getProduct().getStore().getId()
                : command.getCategory().getStore().getId();
        return connectionFor(storeId, command.getCompanyId());
    }

    private PosConnection connectionFor(Long storeId, Long companyId) {
        return companyId == null ? null : connections.findByCompanyId(companyId)
                .filter(c -> c.getStore().getId().equals(storeId)).orElse(null);
    }

    /**
     * {@code 409 VERSION_CONFLICT}: el producto cambió en el POS después de abrir el formulario. Primero se toma el
     * estado vigente (la vitrina muestra lo del POS); después se funde por campo.
     *
     * @return el comando nuevo si la fusión reenvió algo solo, para intentarlo de inmediato
     */
    @Transactional
    public Optional<PosCatalogCommand> onConflict(String commandId, Map<String, Object> details) {
        PosCatalogCommand command = commands.findByCommandId(commandId).orElse(null);
        if (command == null || command.getStatus() != PosCatalogCommand.Status.PENDING) {
            return Optional.empty();
        }
        Map<String, Object> current = map(details == null ? null : details.get("current"));
        if (command.getKind() == PosCatalogCommand.Kind.CATEGORY_EDIT) {
            applyCategoryState(command, current);
            command.setError("La categoría cambió en UvoPOS mientras la editabas: revisa cómo quedó y vuelve a guardar.");
            command.setStatus(PosCatalogCommand.Status.REJECTED);
            command.setResolvedAt(Instant.now());
            return Optional.empty();
        }
        applyState(command, current);
        if (command.getVariation() != null && command.getKind() == PosCatalogCommand.Kind.PRODUCT_EDIT) {
            command.setError("La variante cambió en UvoPOS mientras la editabas: revisa cómo quedó y vuelve a guardar.");
            command.setStatus(PosCatalogCommand.Status.REJECTED);
            command.setResolvedAt(Instant.now());
            return Optional.empty();
        }
        if (command.getKind() != PosCatalogCommand.Kind.PRODUCT_EDIT) {
            // Un recuento sobre una versión vieja: el stock cambió después de contar, y sumar el ajuste sería inventar.
            command.setError("El producto cambió en UvoPOS después de contar: vuelve a contar y ajusta de nuevo.");
            command.setStatus(PosCatalogCommand.Status.REJECTED);
            command.setResolvedAt(Instant.now());
            return Optional.empty();
        }

        Map<String, Object> resend = new LinkedHashMap<>();
        Map<String, Object> clashing = new LinkedHashMap<>();
        command.getChanges().forEach((field, mine) -> {
            Object theirs = current.get(field);
            Object base = command.getBaseValues().get(field);
            if (same(theirs, mine)) {
                return;
            }
            if (same(theirs, base)) {
                resend.put(field, mine);
            } else {
                Map<String, Object> clash = new LinkedHashMap<>();
                clash.put("base", base);
                clash.put("mine", mine);
                clash.put("theirs", theirs);
                clashing.put(field, clash);
            }
        });
        long version = number(current.get("version"));
        if (!clashing.isEmpty()) {
            Map<String, Object> conflict = new LinkedHashMap<>();
            conflict.put("version", version);
            conflict.put("fields", clashing);
            conflict.put("pending", resend);
            command.setConflict(conflict);
            command.setStatus(PosCatalogCommand.Status.CONFLICT);
            log.info("Comando de catálogo {} en conflicto en {}", commandId, clashing.keySet());
            return Optional.empty();
        }
        close(command, PosCatalogCommand.Status.SUPERSEDED);
        if (resend.isEmpty()) {
            return Optional.empty();
        }
        Product product = command.getProduct();
        Target target = linkOf(product).orElse(null);
        if (target == null) {
            command.setError("La conexión dejó de admitir comandos antes de reenviar el cambio.");
            return Optional.empty();
        }
        log.info("Comando de catálogo {}: el POS cambió otros campos; se reenvía {} sobre la versión {}",
                commandId, resend.keySet(), version);
        return Optional.of(enqueueEdit(target, product, version, currentValues(product), resend, command.getActorEmail()));
    }

    // ------------------------------------------------------------------------------------- el panel

    /**
     * La persona resuelve un conflicto: {@code choices} dice, por cada campo en choque, {@code mine} o {@code theirs}.
     * Lo elegido como propio, junto con lo que no chocaba, se manda en un comando nuevo sobre la versión vigente.
     */
    @Transactional
    public Optional<PosCatalogCommand> resolve(Long productId, Long commandRowId, Map<String, String> choices) {
        PosCatalogCommand command = owned(productId, commandRowId);
        if (command.getStatus() != PosCatalogCommand.Status.CONFLICT) {
            throw new BusinessException("Este cambio ya no está en conflicto.");
        }
        Map<String, Object> fields = map(command.getConflict().get("fields"));
        Map<String, Object> send = new LinkedHashMap<>(map(command.getConflict().get("pending")));
        for (String field : fields.keySet()) {
            String choice = choices == null ? null : choices.get(field);
            if (!"mine".equals(choice) && !"theirs".equals(choice)) {
                throw new BusinessException("Elige «Tu cambio» o «Cambio del POS» para cada campo en conflicto.");
            }
            if ("mine".equals(choice)) {
                send.put(field, map(fields.get(field)).get("mine"));
            }
        }
        Product product = command.getProduct();
        if (send.isEmpty()) {
            close(command, PosCatalogCommand.Status.DISCARDED);
            return Optional.empty();
        }
        Target target = target(product).orElseThrow(() -> new BusinessException(
                "La conexión con UvoPOS ya no admite cambios desde la tienda."));
        close(command, PosCatalogCommand.Status.SUPERSEDED);
        return Optional.of(enqueueEdit(target, product, target.mapping().getCatalogVersion(), currentValues(product),
                send, actorEmail()));
    }

    /** Descartar un cambio rechazado o en conflicto: se queda lo del POS. */
    @Transactional
    public void discard(Long productId, Long commandRowId) {
        PosCatalogCommand command = owned(productId, commandRowId);
        if (command.getStatus() != PosCatalogCommand.Status.CONFLICT
                && command.getStatus() != PosCatalogCommand.Status.REJECTED) {
            throw new BusinessException("Solo se descarta un cambio rechazado o en conflicto.");
        }
        close(command, PosCatalogCommand.Status.DISCARDED);
    }

    /** El comando abierto más reciente del producto, para el panel. */
    @Transactional(readOnly = true)
    public Optional<PosCatalogCommand> openCommand(Long productId) {
        return commands.findByProductIdAndStatusInOrderByIdDesc(productId, List.of(PosCatalogCommand.Status.PENDING,
                PosCatalogCommand.Status.CONFLICT, PosCatalogCommand.Status.REJECTED)).stream().findFirst();
    }

    /** Si la fila del outbox de un comando pendiente quedó fallida (se reintenta desde «Envíos fallidos»). */
    @Transactional(readOnly = true)
    public Optional<String> outboxFailure(PosCatalogCommand command) {
        Long storeId = command.getProduct() != null ? command.getProduct().getStore().getId()
                : command.getCategory().getStore().getId();
        return outbox.findByStoreIdAndDedupKey(storeId, DEDUP_PREFIX + command.getCommandId())
                .filter(message -> message.getStatus() == OutboxStatus.FAILED)
                .map(message -> message.getLastError() == null ? "" : message.getLastError());
    }

    // ------------------------------------------------------------------------------------- apoyo

    private PosCatalogCommand owned(Long productId, Long commandRowId) {
        return commands.findById(commandRowId)
                .filter(c -> c.getProduct() != null && c.getProduct().getId().equals(productId))
                .filter(c -> c.getProduct().getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new java.util.NoSuchElementException("Comando " + commandRowId + " no encontrado"));
    }

    /** El estado que devolvió el POS, por el camino de {@code product.state}; el SKU, que ese camino no escribe, aparte. */
    private void applyState(PosCatalogCommand command, Map<String, Object> state) {
        if (state.isEmpty()) {
            log.warn("El POS respondió el comando {} sin estado del producto", command.getCommandId());
            return;
        }
        boolean linked = command.getVariation() != null || mappings.findByProductIdIn(List.of(command.getProduct().getId()))
                .stream().anyMatch(m -> Objects.equals(m.getCompanyId(), command.getCompanyId())
                        && Objects.equals(m.getExternalId(), command.getExternalId()));
        PosConnection connection = linked ? connectionOf(command) : null;
        if (connection == null) {
            return;
        }
        stateService.applyProduct(connection, new PosCatalogStateService.ProductState(
                number(state.get("product_id")), number(state.get("version")), text(state.get("sku")),
                text(state.get("barcode")), text(state.get("name")),
                state.get("price") == null ? null : number(state.get("price")),
                Boolean.TRUE.equals(state.get("tax_exempt")), text(state.get("kind")),
                state.get("stock_web") == null ? null : number(state.get("stock_web")),
                state.get("category_id") == null ? null : number(state.get("category_id")),
                !Boolean.FALSE.equals(state.get("active")), !Boolean.FALSE.equals(state.get("published")),
                text(state.get("client_ref"))));
        String sku = text(state.get("sku"));
        if (sku != null && !sku.isBlank() && command.getVariation() != null) {
            Long storeId = command.getProduct().getStore().getId();
            variations.findById(command.getVariation().getId())
                    .filter(v -> !sku.equals(v.getSku()))
                    .filter(v -> !variations.existsByStoreIdAndSku(storeId, sku)
                            && products.findByStoreIdAndSku(storeId, sku).isEmpty())
                    .ifPresent(v -> v.setSku(sku));
            return;
        }
        if (sku != null && !sku.isBlank()) {
            products.findById(command.getProduct().getId())
                    .filter(p -> !sku.equals(p.getSku()))
                    .filter(p -> products.findByStoreIdAndSku(p.getStore().getId(), sku).isEmpty())
                    .ifPresent(p -> p.setSku(sku));
        }
    }

    private static Map<String, Object> currentValues(Product product) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("name", product.getName());
        values.put("sku", product.getSku());
        values.put("price", product.getPrice() == null ? null : product.getPrice().longValue());
        values.put("published", product.isActive());
        return values;
    }

    private static void close(PosCatalogCommand command, PosCatalogCommand.Status status) {
        command.setStatus(status);
        command.setResolvedAt(Instant.now());
    }

    private static String actorEmail() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof org.uvo.uvostore.security.AuthPrincipal principal) {
            return principal.subject();
        }
        return null;
    }

    /** Igual en el sentido de la fusión: un número es el mismo aunque venga como 9990 o 9990.0. */
    static boolean same(Object a, Object b) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a instanceof Number || b instanceof Number) {
            try {
                return new BigDecimal(a.toString()).compareTo(new BigDecimal(b.toString())) == 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return a.toString().trim().equals(b.toString().trim());
    }

    private static boolean differs(String incoming, String stored) {
        if (incoming == null || incoming.isBlank()) {
            return false;
        }
        return !incoming.trim().equals(stored == null ? null : stored.trim());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(value));
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    static List<String> fieldsOf(PosCatalogCommand command) {
        return new ArrayList<>(command.getChanges().keySet());
    }
}
