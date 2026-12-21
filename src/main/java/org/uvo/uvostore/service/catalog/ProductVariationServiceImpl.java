package org.uvo.uvostore.service.catalog;

import jakarta.transaction.Transactional;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Service;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductImage;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.ProductVariationAttribute;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.repository.AttributeValueRepository;
import org.uvo.uvostore.repository.OrderItemRepository;
import org.uvo.uvostore.repository.ProductImageRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductVariationAttributeRepository;
import org.uvo.uvostore.repository.ProductVariationRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Las variantes de un producto (talla, color…), desde el panel.
 *
 * <p>Etapa 1 por rubro: hasta aquí el panel no podía crearlas, y este servicio aceptaba casi cualquier cosa (una
 * variante sin valores, en un producto simple, con la combinación de otra, con precio 0 o un SKU de otro producto). Las
 * reglas van aquí, con mensajes que el panel muestra tal cual, y no en {@code @Valid}, que da un aviso genérico.
 */
@Service
public class ProductVariationServiceImpl implements ProductVariationService {

    private final ProductRepository productRepository;
    private final ProductVariationRepository variationRepository;
    private final AttributeValueRepository attributeValueRepository;
    private final ProductVariationAttributeRepository variationAttributeRepository;
    private final PosCatalogOwnership posOwnership;
    private final AuditTrail auditTrail;
    private final OrderItemRepository orderItemRepository;
    private final ProductImageRepository productImageRepository;
    private final SkuGuard skuGuard;

    public ProductVariationServiceImpl(ProductRepository productRepository, ProductVariationRepository variationRepository,
                                       AttributeValueRepository attributeValueRepository,
                                       ProductVariationAttributeRepository variationAttributeRepository,
                                       PosCatalogOwnership posOwnership, AuditTrail auditTrail,
                                       OrderItemRepository orderItemRepository,
                                       ProductImageRepository productImageRepository, SkuGuard skuGuard) {
        this.productRepository = productRepository;
        this.variationRepository = variationRepository;
        this.attributeValueRepository = attributeValueRepository;
        this.variationAttributeRepository = variationAttributeRepository;
        this.posOwnership = posOwnership;
        this.auditTrail = auditTrail;
        this.orderItemRepository = orderItemRepository;
        this.productImageRepository = productImageRepository;
        this.skuGuard = skuGuard;
    }

    // POS-5: las tres escrituras bloquean el producto padre antes de tocar la variación, que es el orden de todo lo
    // que escribe variaciones (la venta en OrderInventoryService.decrementVariation). Con el orden contrario, editar
    // una variación en el panel y vender otra del mismo producto podían quedar esperándose mutuamente.
    @Override
    @Transactional
    public ProductVariation addVariation(Long productId, VariationCommand command) {
        Product product = productRepository.findByIdForUpdate(productId)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product " + productId + " not found"));
        // POS-2: recalculateParentAggregate reescribiría el precio y el stock que gestiona UvoPOS. Va antes que el resto
        // para que el aviso del POS no cambie.
        posOwnership.requireNotMapped(productId);
        requireVariable(product);
        if (command.price() == null) {
            throw new BusinessException("Indica el precio de la variante.");
        }
        checkAmounts(command);
        checkCompareAtPrice(command.compareAtPrice(), command.price());
        List<AttributeValue> values = resolveValues(product, null, command.attributeValueIdsByAttributeId());
        Long storeId = TenantContext.requireStoreId();
        String sku = isBlank(command.sku()) ? skuGuard.generate(storeId, product.getSku(), values) : command.sku().trim();
        skuGuard.requireFree(storeId, sku, null, null);
        String image = imagePath(product, command.imageId());

        ProductVariation variation = new ProductVariation();
        variation.setStore(TenantContext.requireCurrent());
        variation.setProduct(product);
        variation.setSku(sku);
        variation.setPrice(command.price());
        variation.setStock(command.stock() != null ? command.stock() : 0);
        variation.setCompareAtPrice(command.compareAtPrice());
        variation.setWeight(command.weight());
        variation.setImage(image);
        variation.setActive(command.active() == null || command.active());
        ProductVariation saved = variationRepository.save(variation);
        for (AttributeValue value : values) {
            link(saved, value);
        }
        addIfLoaded(product.getVariations(), saved);

        recalculateParentAggregate(productId);
        return saved;
    }

    @Override
    @Transactional
    public ProductVariation updateVariation(Long productId, Long variationId, VariationCommand command) {
        ProductVariation variation = findVariation(variationId);
        // POS-2: el producto de la variante, no el {productId} de la ruta: con la ruta de un producto sin mapeo no se
        // llega a la variante de uno mapeado.
        // IMP-08: una variación vinculada a un Producto del POS conserva su SKU, su precio y su stock.
        posOwnership.requireNotMapped(variation.getProduct().getId());
        requireRoute(productId, variation);
        Product product = variation.getProduct();
        requireVariable(product);
        posOwnership.checkVariationUpdate(variation, command.sku(), command.price(), command.stock());
        checkAmounts(command);
        checkCompareAtPrice(command.compareAtPrice(), command.price() != null ? command.price() : variation.getPrice());
        Map<Long, Long> requested = command.attributeValueIdsByAttributeId();
        List<AttributeValue> values = requested == null || requested.isEmpty()
                ? null
                : resolveValues(product, variationId, requested);
        Long storeId = TenantContext.requireStoreId();
        String sku = variation.getSku();
        if (command.sku() != null) {
            sku = isBlank(command.sku())
                    ? skuGuard.generate(storeId, product.getSku(), values != null ? values : VariantOptions.valuesOf(variation))
                    : command.sku().trim();
            if (!sku.equals(variation.getSku())) {
                skuGuard.requireFree(storeId, sku, null, variationId);
            }
        }
        String image = imagePath(product, command.imageId());
        productRepository.findByIdForUpdate(productId);

        BigDecimal previousPrice = variation.getPrice();
        variation.setSku(sku);
        if (command.price() != null) {
            variation.setPrice(command.price());
        }
        if (command.stock() != null) {
            variation.setStock(command.stock());
        }
        variation.setCompareAtPrice(command.compareAtPrice());
        variation.setWeight(command.weight());
        variation.setImage(image);
        if (command.active() != null) {
            variation.setActive(command.active());
        }
        ProductVariation saved = variationRepository.save(variation);
        // PROD-18. Solo el precio, como en el producto.
        AuditDiff diff = AuditDiff.create().value("price", previousPrice, saved.getPrice());
        if (diff.hasChanges()) {
            auditTrail.record(AuditEntry.of(AuditAction.VARIATION_PRICE_UPDATE, AuditTargetType.PRODUCT_VARIATION,
                            saved.getId())
                    .details(diff.with("productId", saved.getProduct().getId()).with("sku", saved.getSku())));
        }
        if (values != null) {
            replaceValues(saved, values);
        }

        recalculateParentAggregate(productId);
        return saved;
    }

    @Override
    @Transactional
    public void deleteVariation(Long productId, Long variationId) {
        ProductVariation variation = findVariation(variationId);
        posOwnership.requireNotMapped(variation.getProduct().getId());
        requireRoute(productId, variation);
        posOwnership.requireNotLinked(variation);
        // V40. order_items la referencia con ON DELETE RESTRICT: antes la base lo rechazaba como un 500 sin
        // explicación. Las variantes no se descontinúan; se desactivan.
        if (orderItemRepository.existsByVariationId(variationId)) {
            throw new BusinessException("Esta variante tiene ventas: desactívala en lugar de eliminarla.");
        }
        Product product = productRepository.findByIdForUpdate(productId).orElseThrow();

        variationAttributeRepository.deleteByVariationId(variationId);
        // Fuera de la colección del padre, que la guarda en cascada: si no, un vaciado posterior la devolvería.
        product.getVariations().remove(variation);
        variationRepository.delete(variation);

        recalculateParentAggregate(productId);
    }

    /**
     * El padre resume sus variantes activas: el stock es la suma y el precio el de la más barata, el "desde" de la tienda.
     * Sin variantes activas, el precio queda en 0. Las desactivadas no cuentan, igual que en
     * {@code ProductRepository.recalculateStockFromVariations} y {@code PosCatalogWriter.recalculateParent}: si no, la
     * siguiente venta volvía a sumarlas.
     */
    @Override
    @Transactional
    public void recalculateParentAggregate(Long productId) {
        List<ProductVariation> variations = variationRepository.findByProductIdAndActiveTrue(productId);

        int totalStock = variations.stream().mapToInt(ProductVariation::getStock).sum();
        BigDecimal minPrice = variations.stream()
                .map(ProductVariation::getPrice).min(BigDecimal::compareTo).orElse(BigDecimal.ZERO);

        Product product = productRepository.findById(productId)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product " + productId + " not found"));
        product.setStock(totalStock);
        product.setPrice(minPrice);
        productRepository.save(product);
    }

    // --- reglas ----------------------------------------------------------------------------------------

    private ProductVariation findVariation(Long variationId) {
        return variationRepository.findById(variationId)
                .filter(v -> v.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product variation " + variationId + " not found"));
    }

    private static void requireRoute(Long productId, ProductVariation variation) {
        if (!variation.getProduct().getId().equals(productId)) {
            throw new NoSuchElementException("Product variation " + variation.getId() + " not found");
        }
    }

    private static void requireVariable(Product product) {
        if (product.getProductType() != ProductType.VARIABLE) {
            throw new BusinessException("Este producto no tiene variantes: es un producto simple. Para vender tallas o "
                    + "colores, crea un producto con variantes.");
        }
    }

    private static void checkAmounts(VariationCommand command) {
        if (command.price() != null && command.price().signum() <= 0) {
            throw new BusinessException("El precio de la variante debe ser mayor que 0.");
        }
        if (command.stock() != null && command.stock() < 0) {
            throw new BusinessException("El stock de la variante no puede ser negativo.");
        }
        if (command.weight() != null && command.weight().signum() < 0) {
            throw new BusinessException("El peso de la variante no puede ser negativo.");
        }
    }

    // El precio normal es el que se tacha en la tienda: si no es mayor que el precio, no hay rebaja que mostrar.
    private static void checkCompareAtPrice(BigDecimal compareAtPrice, BigDecimal price) {
        if (compareAtPrice != null && (price == null || compareAtPrice.compareTo(price) <= 0)) {
            throw new BusinessException("El precio normal debe ser mayor que el precio de la variante. Si no está "
                    + "rebajada, déjalo vacío.");
        }
    }

    /**
     * Los valores pedidos, en el orden de {@link VariantOptions}. Cada uno debe ser del atributo de su clave y de la
     * tienda; la variante debe usar los mismos atributos que las demás del producto y no repetir la combinación de
     * ninguna, aunque esté desactivada (se reactiva, no se duplica).
     */
    private List<AttributeValue> resolveValues(Product product, Long selfId, Map<Long, Long> requested) {
        if (requested == null || requested.isEmpty()) {
            throw new BusinessException("Elige al menos un valor para la variante, por ejemplo una talla o un color.");
        }
        Long storeId = TenantContext.requireStoreId();
        List<AttributeValue> values = new ArrayList<>();
        for (Map.Entry<Long, Long> entry : requested.entrySet()) {
            Long attributeId = entry.getKey();
            Long valueId = entry.getValue();
            AttributeValue value = valueId == null ? null : attributeValueRepository.findById(valueId)
                    .filter(v -> v.getStore() != null && v.getStore().getId().equals(storeId))
                    .filter(v -> v.getAttribute().getId().equals(attributeId))
                    .orElse(null);
            if (value == null) {
                throw new BusinessException("Uno de los valores elegidos no existe o no es de ese atributo. Recarga la "
                        + "página e inténtalo de nuevo.");
            }
            values.add(value);
        }
        values.sort(Comparator.comparing(AttributeValue::getAttribute, VariantOptions.attributeOrder()));

        Map<Long, Long> combination = values.stream()
                .collect(Collectors.toMap(v -> v.getAttribute().getId(), AttributeValue::getId));
        for (ProductVariation other : variationRepository.findByProductId(product.getId())) {
            if (other.getId().equals(selfId)) {
                continue;
            }
            Map<Long, Long> otherCombination = combinationOf(other);
            if (otherCombination.isEmpty()) {
                // Una variante antigua sin valores (creada antes de esta etapa) no fija atributos.
                continue;
            }
            if (!otherCombination.keySet().equals(combination.keySet())) {
                throw new BusinessException("Las variantes de este producto usan " + attributeNames(other)
                        + ": esta variante debe usar los mismos atributos.");
            }
            if (otherCombination.equals(combination)) {
                throw new BusinessException("Ya existe la variante «" + VariantOptions.label(other) + "» en este producto"
                        + (other.isActive() ? "." : ", desactivada: actívala en lugar de crear otra."));
            }
        }
        return values;
    }

    private static Map<Long, Long> combinationOf(ProductVariation variation) {
        Map<Long, Long> combination = new HashMap<>();
        for (ProductVariationAttribute link : variation.getAttributeAssignments()) {
            combination.put(link.getAttribute().getId(), link.getAttributeValue().getId());
        }
        return combination;
    }

    private static String attributeNames(ProductVariation variation) {
        List<String> names = VariantOptions.valuesOf(variation).stream().map(v -> v.getAttribute().getName()).toList();
        if (names.size() == 1) {
            return names.getFirst();
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " y " + names.getLast();
    }

    /** La ruta de una de las fotos del producto, para que la URL de la variante sea la misma que la de la galería. */
    private String imagePath(Product product, Long imageId) {
        if (imageId == null) {
            return null;
        }
        return productImageRepository.findById(imageId)
                .filter(image -> image.getProduct().getId().equals(product.getId()))
                .map(ProductImage::getImagePath)
                .orElseThrow(() -> new BusinessException("La foto elegida no es de este producto. Recarga la página."));
    }

    private void link(ProductVariation variation, AttributeValue value) {
        ProductVariationAttribute link = new ProductVariationAttribute();
        link.setStore(TenantContext.requireCurrent());
        link.setVariation(variation);
        link.setAttributeValue(value);
        link.setAttribute(value.getAttribute());
        addIfLoaded(variation.getAttributeAssignments(), variationAttributeRepository.save(link));
    }

    /**
     * Las colecciones de la sesión se mantienen al día para quien arma la respuesta en la misma transacción. Solo si ya
     * están cargadas: a una sin cargar Hibernate le encola el elemento, y al cargarla de la base lo vería dos veces.
     */
    private static <T> void addIfLoaded(List<T> collection, T element) {
        if (Hibernate.isInitialized(collection)) {
            collection.add(element);
        }
    }

    /**
     * Los vínculos se actualizan en su lugar. Antes se borraban y se volvían a insertar, y Hibernate ejecuta los inserts
     * antes que los deletes: reasignar un valor chocaba con {@code pva_var_attr_uniq} (un valor por atributo).
     */
    private void replaceValues(ProductVariation variation, List<AttributeValue> values) {
        Set<Long> wanted = values.stream().map(v -> v.getAttribute().getId()).collect(Collectors.toSet());
        Map<Long, ProductVariationAttribute> current = new HashMap<>();
        for (ProductVariationAttribute link : variationAttributeRepository.findByVariationId(variation.getId())) {
            if (wanted.contains(link.getAttribute().getId())) {
                current.put(link.getAttribute().getId(), link);
            } else {
                variation.getAttributeAssignments().remove(link);
                variationAttributeRepository.delete(link);
            }
        }
        for (AttributeValue value : values) {
            ProductVariationAttribute link = current.get(value.getAttribute().getId());
            if (link == null) {
                link(variation, value);
            } else if (!Objects.equals(link.getAttributeValue().getId(), value.getId())) {
                link.setAttributeValue(value);
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
