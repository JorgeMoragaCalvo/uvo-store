package org.uvo.uvostore.service.catalog;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.pos.ProductSyncMapping;
import org.uvo.uvostore.entity.pos.enums.SyncStatus;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductSyncMappingRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.BusinessException;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * POS-2. Qué campos de un producto son de UvoPOS y, por tanto, no se editan en el panel.
 *
 * <p>Antes el panel no consultaba {@code ProductSyncMapping}: un administrador podía cambiar el precio o el
 * stock de un producto sincronizado, el cambio no llegaba al POS y la siguiente sincronización lo pisaba.
 *
 * <p><b>La regla es la del webhook {@code product.updated}</b> ({@code PosWebhookServiceImpl}), que es lo que
 * de verdad escribe el POS: solo cuentan los mapeos {@code ACTIVE}, y cada flag cubre lo mismo que allí
 * ({@code syncName} también el slug, {@code syncDescription} solo {@code description}). El SKU se bloquea con
 * cualquier mapeo activo, aunque no tenga flag: es la identidad del producto en el POS. Con dos empresas manda
 * la unión de sus flags.
 *
 * <p>No depende de {@code PosIntegrationPolicy}. Un mapeo solo nace por la superficie de entrada del POS, así
 * que el producto viene de allí aunque la integración esté apagada en este momento.
 *
 * <p>Lo que no está aquí sigue siendo de la web: la descripción corta (la "descripción comercial"), las
 * imágenes, el destacado, el estado, la categoría y los campos de meta y de oferta. Crear productos tampoco se
 * restringe: uno creado en el panel no tiene mapeo y es editable entero.
 */
@Service
public class PosCatalogOwnership {

    private final ProductSyncMappingRepository mappingRepository;
    private final ProductRepository productRepository;
    private final org.uvo.uvostore.repository.ProductVariationSyncMappingRepository variantMappingRepository;
    private final org.uvo.uvostore.service.pos.PosCatalogCommandService commandService;

    public PosCatalogOwnership(ProductSyncMappingRepository mappingRepository, ProductRepository productRepository,
                               org.uvo.uvostore.repository.ProductVariationSyncMappingRepository variantMappingRepository,
                               org.uvo.uvostore.service.pos.PosCatalogCommandService commandService) {
        this.mappingRepository = mappingRepository;
        this.productRepository = productRepository;
        this.variantMappingRepository = variantMappingRepository;
        this.commandService = commandService;
    }

    /** Lo que lee el formulario del panel para bloquear los campos. */
    @Transactional(readOnly = true)
    public PosOwnershipDto forProduct(Long productId) {
        // El filtro de tienda va aquí: la consulta de mapeos es por producto, sin tienda, y es este paso el que
        // impide preguntar por el producto de otra.
        Product product = productRepository.findById(productId)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product " + productId + " not found"));
        Set<PosOwnedField> locked = lockedFields(product);
        Optional<org.uvo.uvostore.entity.pos.PosCatalogCommand> open = commandService.openCommand(productId);
        boolean waiting = open.isPresent() && open.get().getStatus() != org.uvo.uvostore.entity.pos.PosCatalogCommand.Status.REJECTED;
        Set<PosOwnedField> commandable = waiting ? EnumSet.noneOf(PosOwnedField.class) : commandableFields(product, locked);
        List<String> lockedNames = locked.stream().filter(f -> !commandable.contains(f)).map(PosOwnedField::formField).toList();
        List<String> commandNames = commandable.stream().map(PosOwnedField::formField).toList();
        PosOwnershipDto.PendingCommand pending = open.map(c -> new PosOwnershipDto.PendingCommand(c.getId(),
                c.getKind().name(), c.getStatus().name(), c.getChanges(), c.getConflict(), c.getError(),
                c.getStatus() == org.uvo.uvostore.entity.pos.PosCatalogCommand.Status.PENDING
                        && commandService.outboxFailure(c).isPresent(),
                c.getCreatedAt())).orElse(null);
        return new PosOwnershipDto(lockedNames, commandNames, pending,
                !waiting && commandService.canPublish(product), !waiting && commandService.canAdjustStock(product));
    }

    /**
     * F4 (S3). Los campos del POS que la persona actual edita mediante comando en este producto: los bloqueados que
     * {@link org.uvo.uvostore.service.pos.PosCatalogCommandService#COMMANDABLE} admite, si la conexión y la persona
     * lo permiten. Vacío si no.
     */
    public Set<PosOwnedField> commandableFields(Product product, Set<PosOwnedField> locked) {
        if (commandService.target(product).isEmpty()) {
            return EnumSet.noneOf(PosOwnedField.class);
        }
        Set<PosOwnedField> fields = EnumSet.noneOf(PosOwnedField.class);
        for (PosOwnedField field : locked) {
            if (org.uvo.uvostore.service.pos.PosCatalogCommandService.COMMANDABLE.contains(field)) {
                fields.add(field);
            }
        }
        return fields;
    }

    public Set<PosOwnedField> lockedFields(Product product) {
        Set<PosOwnedField> locked = EnumSet.noneOf(PosOwnedField.class);
        for (ProductSyncMapping mapping : activeMappings(product.getId())) {
            if (mapping.getExternalId() == null) {
                // IMP-08. El padre de un producto con variantes no es un Producto del POS: su nombre y su SKU son de la
                // tienda. Precio y stock resumen sus variantes, y siguen sin editarse.
                if (mapping.isSyncPrice()) {
                    locked.add(PosOwnedField.PRICE);
                }
                if (mapping.isSyncStock()) {
                    locked.add(PosOwnedField.STOCK);
                    locked.add(PosOwnedField.MANAGE_STOCK);
                }
                continue;
            }
            locked.add(PosOwnedField.SKU);
            if (mapping.isSyncName()) {
                locked.add(PosOwnedField.NAME);
            }
            if (mapping.isSyncDescription()) {
                locked.add(PosOwnedField.DESCRIPTION);
            }
            if (mapping.isSyncPrice()) {
                locked.add(PosOwnedField.PRICE);
            }
            if (mapping.isSyncStock()) {
                // Sin gestión de stock la tienda vendería sin límite lo que el POS cuenta: va con el stock.
                locked.add(PosOwnedField.STOCK);
                locked.add(PosOwnedField.MANAGE_STOCK);
            }
        }
        // F6. En la v2 la publicación es del POS. Antes el interruptor «Activo» del panel solo escribía en la tienda: el
        // producto se veía activo, FrontPOS seguía «No publicado» y la conciliación lo volvía a ocultar sin avisar.
        if (product.getProductType() == ProductType.SIMPLE && commandService.publicationOwnedByPos(product)) {
            locked.add(PosOwnedField.ACTIVE);
        }
        return locked;
    }

    /**
     * Rechaza una actualización que cambie algún campo del POS y devuelve los bloqueados, para que quien
     * actualiza no los escriba. Hay que llamarlo <b>antes de tocar el producto</b>: la consulta de mapeos
     * vuelca la sesión, y un producto ya modificado se escribiría (o reventaría por el slug) antes del rechazo.
     *
     * <p>Un campo bloqueado que no llega ({@code null}) se conserva. Así lo usa el formulario, que no los envía:
     * un valor leído al cargar la página puede haber cambiado por una venta o por el POS, y reenviarlo sería un
     * rechazo falso. Un campo que llega igual al guardado también pasa, para quien reenvía el producto entero.
     */
    public Set<PosOwnedField> checkUpdate(Product stored, ProductCreateCommand command) {
        return checkUpdate(stored, command, EnumSet.noneOf(PosOwnedField.class));
    }

    /**
     * F4 (S3). Como {@link #checkUpdate(Product, ProductCreateCommand)}, sin rechazar los {@code commandable}: esos
     * no se escriben aquí (siguen en el conjunto devuelto), van a UvoPOS como comando.
     */
    public Set<PosOwnedField> checkUpdate(Product stored, ProductCreateCommand command, Set<PosOwnedField> commandable) {
        Set<PosOwnedField> locked = lockedFields(stored);
        List<PosOwnedField> changed = locked.stream()
                .filter(field -> !commandable.contains(field))
                .filter(field -> !field.simpleOnly() || stored.getProductType() == ProductType.SIMPLE)
                .filter(field -> changes(field, stored, command))
                .toList();
        if (!changed.isEmpty()) {
            boolean plural = changed.size() > 1;
            throw new BusinessException("Este producto se sincroniza con UvoPOS: " + labels(changed)
                    + (plural ? " se cambian" : " se cambia") + " en el POS, no en el panel.");
        }
        return locked;
    }

    /**
     * IMP-08. Un producto simple que es un Producto del POS no puede tener variantes: una creada en el panel lo
     * volvería variable sin que el POS lo supiera. En un producto con variantes la agrupación es de la tienda
     * (contrato §4): sus variaciones se crean y se quitan en el panel, y cada una se vincula a su Producto del POS.
     */
    public void requireNotMapped(Long productId) {
        boolean posProduct = activeMappings(productId).stream().anyMatch(mapping -> mapping.getExternalId() != null);
        if (posProduct) {
            throw new BusinessException("Este producto es un Producto de UvoPOS: no puede tener variantes. Crea las "
                    + "variantes en un producto con variantes y vincula cada una a su Producto del POS.");
        }
    }

    /**
     * IMP-08. Una variación vinculada a un Producto del POS: su SKU, su precio y su stock son del POS (§4). Igual que
     * {@link #checkUpdate}, un valor que llega igual al guardado pasa.
     */
    public void checkVariationUpdate(org.uvo.uvostore.entity.catalog.ProductVariation stored, String sku,
                                     BigDecimal price, Integer stock) {
        if (!isLinked(stored)) {
            return;
        }
        boolean changed = differs(sku, stored.getSku()) || differs(price, stored.getPrice())
                || (stock != null && stock != stored.getStock());
        if (changed) {
            throw new BusinessException("Esta variante es un Producto de UvoPOS: el SKU, el precio y el stock se "
                    + "cambian en el POS, no en el panel.");
        }
    }

    /** IMP-08. Una variación vinculada no se borra: primero se desvincula. */
    public void requireNotLinked(org.uvo.uvostore.entity.catalog.ProductVariation variation) {
        if (isLinked(variation)) {
            throw new BusinessException("Esta variante está vinculada a un Producto de UvoPOS: desvincúlala antes de "
                    + "borrarla.");
        }
    }

    private boolean isLinked(org.uvo.uvostore.entity.catalog.ProductVariation variation) {
        return !variantMappingRepository.findByVariationId(variation.getId()).isEmpty();
    }

    // Lista y no Optional: un producto puede estar mapeado a dos empresas (PROD-13b).
    private List<ProductSyncMapping> activeMappings(Long productId) {
        return mappingRepository.findByProductIdIn(List.of(productId)).stream()
                .filter(mapping -> mapping.getSyncStatus() == SyncStatus.ACTIVE)
                .toList();
    }

    private static boolean changes(PosOwnedField field, Product stored, ProductCreateCommand command) {
        return switch (field) {
            case NAME -> differs(command.name(), stored.getName());
            case DESCRIPTION -> differs(command.description(), stored.getDescription());
            case SKU -> differs(command.sku(), stored.getSku());
            case PRICE -> differs(command.price(), stored.getPrice());
            case STOCK -> command.stock() != null && command.stock() != stored.getStock();
            case MANAGE_STOCK -> command.manageStock() != null && command.manageStock() != stored.isManageStock();
            case ACTIVE -> command.active() != stored.isActive();
        };
    }

    // Vacío y null valen lo mismo: el formulario manda "" por un campo sin valor.
    private static boolean differs(String incoming, String stored) {
        return incoming != null && !Objects.equals(blankToNull(incoming), blankToNull(stored));
    }

    // compareTo y no equals: 9990 y 9990.00 son el mismo precio.
    private static boolean differs(BigDecimal incoming, BigDecimal stored) {
        return incoming != null && (stored == null || incoming.compareTo(stored) != 0);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String labels(List<PosOwnedField> fields) {
        List<String> labels = fields.stream().map(PosOwnedField::label).toList();
        if (labels.size() == 1) {
            return labels.getFirst();
        }
        return String.join(", ", labels.subList(0, labels.size() - 1)) + " y " + labels.getLast();
    }
}
