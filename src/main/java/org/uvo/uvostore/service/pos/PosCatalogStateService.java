package org.uvo.uvostore.service.pos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.pos.PosCategoryMapping;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.SyncWebhookLog;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.repository.CategoryRepository;
import org.uvo.uvostore.repository.PosCategoryMappingRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductVariationRepository;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Contrato v2 §5: los avisos {@code product.state} y {@code category.state} de AlfozAPI. Cada uno trae el estado
 * completo y una versión; se aplica solo si es más nuevo que lo aplicado (§5.3), así que repetir uno es inocuo.
 *
 * <ul>
 *   <li><b>Producto vinculado:</b> {@link PosCatalogWriter} escribe nombre, precio, exención y stock web según los
 *       flags del mapeo, con su cerrojo y su orden. Además se muestra u oculta: un producto con {@code active = false}
 *       o {@code published = false} se oculta, nunca se borra (las órdenes lo referencian). En la v2 la publicación
 *       la decide la empresa en el POS, así que esto pisa el «activo» del panel para los productos vinculados.</li>
 *   <li><b>Producto sin vincular:</b> si viene publicado y activo, la tienda lo crea como la carga v1
 *       ({@link PosSyncService}); si no, lo ignora. Si trae un {@code client_ref} de esta tienda, lo vincula a ese
 *       producto en vez de crear otro.</li>
 *   <li><b>Categoría:</b> la primera vez crea (o reconoce por nombre) su par en la raíz del árbol; después le cambia
 *       el nombre y la muestra u oculta. Una categoría descontinuada en la tienda no se reactiva.</li>
 * </ul>
 */
@Service
public class PosCatalogStateService {

    private static final Logger LOG = LoggerFactory.getLogger(PosCatalogStateService.class);

    public enum Kind { APPLIED, IGNORED, CONFLICT }

    public record Outcome(Kind kind, String message, SyncWebhookLog log) {
    }

    /** §5.1. {@code stockWeb} es nulo en un servicio. */
    public record ProductState(long productId, long version, String sku, String barcode, String name, Long price,
                               boolean taxExempt, String kind, Long stockWeb, Long categoryId, boolean active,
                               boolean published, String clientRef) {
    }

    /** §5.2. */
    public record CategoryState(long categoryId, long version, String name, boolean active) {
    }

    private final PosProductResolver resolver;
    private final PosCatalogWriter writer;
    private final PosSyncService syncService;
    private final PosInitialLoadService initialLoad;
    private final PosInboundLog inboundLog;
    private final ProductRepository productRepository;
    private final ProductVariationRepository variationRepository;
    private final CategoryRepository categoryRepository;
    private final PosCategoryMappingRepository categoryMappingRepository;

    public PosCatalogStateService(PosProductResolver resolver, PosCatalogWriter writer, PosSyncService syncService,
                                  PosInitialLoadService initialLoad, PosInboundLog inboundLog,
                                  ProductRepository productRepository, ProductVariationRepository variationRepository,
                                  CategoryRepository categoryRepository,
                                  PosCategoryMappingRepository categoryMappingRepository) {
        this.resolver = resolver;
        this.writer = writer;
        this.syncService = syncService;
        this.initialLoad = initialLoad;
        this.inboundLog = inboundLog;
        this.productRepository = productRepository;
        this.variationRepository = variationRepository;
        this.categoryRepository = categoryRepository;
        this.categoryMappingRepository = categoryMappingRepository;
    }

    @Transactional
    public Outcome applyProduct(PosConnection connection, ProductState state) {
        Long companyId = connection.getCompanyId();
        boolean visible = state.active() && state.published();
        Optional<PosTarget> target = resolver.resolve(companyId, state.productId());

        if (target.isEmpty() && visible && state.clientRef() != null) {
            // La tienda lo creó y el POS ya lo conoce por su client_ref: se vincula en vez de duplicarlo.
            initialLoad.linkOwnProduct(connection, state.clientRef(), state.productId());
            target = resolver.resolve(companyId, state.productId());
        }

        if (target.isEmpty()) {
            if (!visible) {
                SyncWebhookLog log = inboundLog.open(companyId, "product.state", payloadOf(state));
                return new Outcome(Kind.IGNORED, "Producto no publicado y sin vincular: se ignora.",
                        inboundLog.discarded(log, "Producto no publicado y sin vincular"));
            }
            SyncProductResult created = syncService.syncProduct(connection, new SyncProductCommand(state.productId(),
                    state.sku(), state.name(), null, money(state.price()), stockOf(state, 0), null,
                    categoryName(companyId, state.categoryId()), true, state.version(), state.taxExempt()));
            if (created.productId() != null && "SERVICE".equals(state.kind())) {
                productRepository.findById(created.productId()).ifPresent(p -> p.setManageStock(false));
            }
            SyncWebhookLog log = inboundLog.open(companyId, "product.state", payloadOf(state));
            return created.productId() == null
                    ? new Outcome(Kind.CONFLICT, created.message(), inboundLog.failed(log, created.message()))
                    : new Outcome(Kind.APPLIED, created.message(), inboundLog.success(log, created.message()));
        }

        SyncWebhookLog log = inboundLog.open(companyId, "product.state", payloadOf(state));
        PosTarget found = target.get();
        PosCatalogWriter.Result result = writer.apply(found, state.version(),
                new PosCatalogFields(state.name(), money(state.price()), state.taxExempt(),
                        "SERVICE".equals(state.kind()) ? null : stockOf(state, null)));
        return switch (result.outcome()) {
            case APPLIED -> {
                setVisible(found, visible);
                yield new Outcome(Kind.APPLIED, result.message(), inboundLog.success(log, result.message()));
            }
            case ALREADY_APPLIED, STALE, INACTIVE -> new Outcome(Kind.IGNORED, result.message(),
                    inboundLog.discarded(log, result.message()));
            case MISMATCH -> new Outcome(Kind.CONFLICT, result.message(), inboundLog.failed(log, result.message()));
        };
    }

    @Transactional
    public Outcome applyCategory(PosConnection connection, CategoryState state) {
        Long companyId = connection.getCompanyId();
        Store store = connection.getStore();
        Map<String, Object> payload = new HashMap<>();
        payload.put("category_id", state.categoryId());
        payload.put("version", state.version());
        payload.put("name", state.name());
        payload.put("active", state.active());
        SyncWebhookLog log = inboundLog.open(companyId, "category.state", payload);
        if (state.name() == null || state.name().isBlank()) {
            return new Outcome(Kind.CONFLICT, "La categoría viene sin nombre.", inboundLog.failed(log, "Sin nombre"));
        }
        String name = state.name().trim();

        Optional<PosCategoryMapping> existing = categoryMappingRepository.findByCompanyIdAndExternalId(companyId,
                state.categoryId());
        if (existing.isEmpty()) {
            if (!state.active()) {
                return new Outcome(Kind.IGNORED, "Categoría inactiva y sin vincular: se ignora.",
                        inboundLog.discarded(log, "Categoría inactiva y sin vincular"));
            }
            Category category = findOrCreate(store, name);
            if (category == null) {
                return new Outcome(Kind.IGNORED, "La categoría «" + name + "» está descontinuada en la tienda.",
                        inboundLog.discarded(log, "Categoría descontinuada en la tienda"));
            }
            PosCategoryMapping mapping = new PosCategoryMapping();
            mapping.setCompanyId(companyId);
            mapping.setExternalId(state.categoryId());
            mapping.setCategory(category);
            mapping.setCatalogVersion(state.version());
            categoryMappingRepository.save(mapping);
            return new Outcome(Kind.APPLIED, "Categoría vinculada", inboundLog.success(log, "Categoría vinculada"));
        }

        PosCategoryMapping mapping = existing.get();
        Long applied = mapping.getCatalogVersion();
        if (applied != null && state.version() <= applied) {
            return new Outcome(Kind.IGNORED, "Versión ya aplicada o más vieja.",
                    inboundLog.discarded(log, "Versión " + state.version() + " ya aplicada (" + applied + ")"));
        }
        Category category = mapping.getCategory();
        if (!category.getName().equals(name)) {
            category.setName(name);
        }
        if (category.getDiscontinuedAt() == null) {
            category.setActive(state.active());
        }
        mapping.setCatalogVersion(state.version());
        return new Outcome(Kind.APPLIED, "Categoría actualizada", inboundLog.success(log, "Categoría actualizada"));
    }

    // ------------------------------------------------------------------------ apoyo

    private void setVisible(PosTarget target, boolean visible) {
        if (target instanceof PosTarget.Variant variant) {
            ProductVariation variation = variationRepository.findById(variant.variantMapping().getVariation().getId())
                    .orElseThrow();
            variation.setActive(visible);
        } else {
            Product product = productRepository.findById(target.productId()).orElseThrow();
            if (product.getDiscontinuedAt() == null) {
                product.setActive(visible);
            }
        }
    }

    private String categoryName(Long companyId, Long posCategoryId) {
        if (posCategoryId == null) {
            return null;
        }
        return categoryMappingRepository.findByCompanyIdAndExternalId(companyId, posCategoryId)
                .map(m -> m.getCategory().getName()).orElse(null);
    }

    private Category findOrCreate(Store store, String name) {
        String slugified = PosCatalogWriter.slugify(name);
        String slug = slugified.isEmpty() ? "categoria" : slugified;
        Optional<Category> found = categoryRepository.findByStoreIdAndName(store.getId(), name)
                .or(() -> categoryRepository.findByStoreIdAndSlug(store.getId(), slug));
        if (found.isPresent()) {
            return found.get().getDiscontinuedAt() != null ? null : found.get();
        }
        Category category = new Category();
        category.setStore(store);
        category.setName(name);
        category.setSlug(slug);
        category.setDescription("Categoría sincronizada desde UvoPOS");
        category.setActive(true);
        LOG.info("Categoría «{}» creada desde el POS en la tienda {}", name, store.getId());
        return categoryRepository.save(category);
    }

    private static BigDecimal money(Long price) {
        if (price == null) {
            throw new BusinessException("El producto viene sin precio.");
        }
        return BigDecimal.valueOf(price);
    }

    private static Integer stockOf(ProductState state, Integer fallback) {
        if (state.stockWeb() == null) {
            return fallback;
        }
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, state.stockWeb()));
    }

    private static Map<String, Object> payloadOf(ProductState s) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("product_id", s.productId());
        payload.put("version", s.version());
        payload.put("sku", s.sku());
        payload.put("name", s.name());
        payload.put("price", s.price());
        payload.put("kind", s.kind());
        payload.put("stock_web", s.stockWeb());
        payload.put("category_id", s.categoryId());
        payload.put("active", s.active());
        payload.put("published", s.published());
        payload.put("client_ref", s.clientRef());
        return payload;
    }
}
