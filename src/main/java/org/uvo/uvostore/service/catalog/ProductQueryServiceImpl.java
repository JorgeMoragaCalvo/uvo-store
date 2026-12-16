package org.uvo.uvostore.service.catalog;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductSpec;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.settings.StoreSettings;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductSpecRepository;
import org.uvo.uvostore.repository.StoreSettingsRepository;
import org.uvo.uvostore.security.TenantContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

@Service
public class ProductQueryServiceImpl implements ProductQueryService {

    /** El mismo valor por defecto que {@link StoreSettings#getNewProductsDays()}, para una tienda sin ajustes guardados. */
    private static final int DEFAULT_NEW_PRODUCTS_DAYS = 30;

    /** Cuántos nombres de características se sugieren en el formulario. */
    private static final int MAX_SPEC_NAMES = 200;

    private final ProductRepository productRepository;
    private final ProductSpecRepository productSpecRepository;
    private final FileStorageService fileStorageService;
    private final StoreSettingsRepository storeSettingsRepository;

    public ProductQueryServiceImpl(ProductRepository productRepository, ProductSpecRepository productSpecRepository,
                                   FileStorageService fileStorageService,
                                   StoreSettingsRepository storeSettingsRepository) {
        this.productRepository = productRepository;
        this.productSpecRepository = productSpecRepository;
        this.fileStorageService = fileStorageService;
        this.storeSettingsRepository = storeSettingsRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ProductDto> search(ProductSearchCriteria criteria, Pageable pageable) {
        Specification<Product> spec = buildSpecification(criteria);
        return productRepository.findAll(spec, pageable).map(product -> ProductDtoMapper.toDto(product, fileStorageService));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProductDto> featured(int limit) {
        return productRepository.findByStoreIdAndIsFeaturedTrueAndActiveTrue(TenantContext.requireStoreId()).stream()
                .limit(limit)
                .map(product -> ProductDtoMapper.toDto(product, fileStorageService))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ProductDto getBySlug(String slug) {
        Product product = productRepository.findByStoreIdAndSlug(TenantContext.requireStoreId(), slug)
                .filter(Product::isActive)
                .orElseThrow(() -> new NoSuchElementException("Product " + slug + " not found"));
        return ProductDtoMapper.toDto(product, fileStorageService);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProductDto> related(String slug, int limit) {
        Long storeId = TenantContext.requireStoreId();
        Product product = productRepository.findByStoreIdAndSlug(storeId, slug)
                .orElseThrow(() -> new NoSuchElementException("Product " + slug + " not found"));
        if (product.getCategory() == null) {
            return List.of();
        }

        return productRepository.findByStoreIdAndCategoryId(storeId, product.getCategory().getId()).stream()
                .filter(Product::isActive)
                .filter(p -> !p.getId().equals(product.getId()))
                .filter(this::isInStock)
                .limit(limit)
                .map(p -> ProductDtoMapper.toDto(p, fileStorageService))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ProductDto getById(Long id) {
        Product product = productRepository.findById(id)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product " + id + " not found"));
        return ProductDtoMapper.toDto(product, fileStorageService);
    }

    @Override
    @Transactional(readOnly = true)
    public ProductPricingDto getPricing(Long id) {
        Product product = productRepository.findById(id)
                .filter(p -> p.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Product " + id + " not found"));
        return new ProductPricingDto(product.getPrice(), product.isOnSale(), product.getSalePrice(),
                product.getDiscountPercentage(), product.getSaleStartsAt(), product.getSaleEndsAt());
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ProductDto> searchAdmin(AdminProductSearchCriteria criteria, Pageable pageable) {
        return productRepository.findAll(buildAdminSpecification(criteria), pageable)
                .map(product -> ProductDtoMapper.toDto(product, fileStorageService));
    }

    @Override
    @Transactional(readOnly = true)
    public AdminProductStatsDto getStats() {
        Long storeId = TenantContext.requireStoreId();
        // V40: las cifras del panel son las de su lista, que no muestra los descontinuados.
        long total = productRepository.count((root, query, cb) -> cb.and(
                cb.equal(root.get("store").get("id"), storeId), cb.isNull(root.get("discontinuedAt"))));
        long active = productRepository.count((root, query, cb) -> cb.and(
                cb.equal(root.get("store").get("id"), storeId), cb.isTrue(root.get("active"))));
        Specification<Product> listed = (root, query, cb) -> cb.and(
                cb.equal(root.get("store").get("id"), storeId), cb.isNull(root.get("discontinuedAt")));
        long outOfStock = productRepository.count(listed.and(outOfStockSpec()));
        long lowStock = productRepository.count(listed.and(lowStockSpec()));
        return new AdminProductStatsDto(total, active, outOfStock, lowStock);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> specNames() {
        return productSpecRepository.findNamesByStoreId(TenantContext.requireStoreId(), Limit.of(MAX_SPEC_NAMES));
    }

    // «Sin stock» y «bajo stock» del panel: las cifras del Dashboard y el filtro stockStatus de la lista usan estas
    // dos, para que no digan cosas distintas. Cuentan productos, no variantes:
    // - Un simple, solo si gestiona stock: con «Gestionar stock» apagado (un servicio, algo a pedido) se vende sin
    //   límite y no puede estar agotado ni «bajo de stock».
    // - Un variable está «sin stock» si ninguna de sus variantes activas tiene unidades (la tienda lo muestra
    //   «Agotado»), y «bajo stock» si alguna variante activa tiene de 1 a 5. Antes no contaban nunca.
    // El umbral de 5 es el mismo de la tienda (LOW_STOCK_THRESHOLD en frontend/src/utils/stock.ts): «bajo stock» en
    // el panel es «¡Últimas N unidades!» en la ficha.
    private static final int LOW_STOCK_THRESHOLD = 5;

    private static Specification<Product> outOfStockSpec() {
        return (root, query, cb) -> {
            Predicate simple = cb.and(
                    cb.equal(root.get("productType"), ProductType.SIMPLE), cb.isTrue(root.get("manageStock")),
                    cb.equal(root.get("stock"), 0));

            Subquery<Long> anyActive = query.subquery(Long.class);
            Root<ProductVariation> active = anyActive.from(ProductVariation.class);
            anyActive.select(active.get("id")).where(
                    cb.equal(active.get("product"), root), cb.isTrue(active.get("active")));
            Subquery<Long> anyWithUnits = query.subquery(Long.class);
            Root<ProductVariation> withUnits = anyWithUnits.from(ProductVariation.class);
            anyWithUnits.select(withUnits.get("id")).where(
                    cb.equal(withUnits.get("product"), root), cb.isTrue(withUnits.get("active")),
                    cb.greaterThan(withUnits.get("stock"), 0));
            // Con al menos una variante activa: uno recién creado, todavía sin variantes, no se cuenta como agotado.
            Predicate variable = cb.and(
                    cb.equal(root.get("productType"), ProductType.VARIABLE),
                    cb.exists(anyActive), cb.not(cb.exists(anyWithUnits)));
            return cb.or(simple, variable);
        };
    }

    private static Specification<Product> lowStockSpec() {
        return (root, query, cb) -> {
            Predicate simple = cb.and(
                    cb.equal(root.get("productType"), ProductType.SIMPLE), cb.isTrue(root.get("manageStock")),
                    cb.greaterThan(root.get("stock"), 0), cb.lessThanOrEqualTo(root.get("stock"), LOW_STOCK_THRESHOLD));

            Subquery<Long> anyLow = query.subquery(Long.class);
            Root<ProductVariation> low = anyLow.from(ProductVariation.class);
            anyLow.select(low.get("id")).where(
                    cb.equal(low.get("product"), root), cb.isTrue(low.get("active")),
                    cb.greaterThan(low.get("stock"), 0), cb.lessThanOrEqualTo(low.get("stock"), LOW_STOCK_THRESHOLD));
            Predicate variable = cb.and(cb.equal(root.get("productType"), ProductType.VARIABLE), cb.exists(anyLow));
            return cb.or(simple, variable);
        };
    }

    private Specification<Product> buildAdminSpecification(AdminProductSearchCriteria criteria) {
        List<Specification<Product>> specs = new ArrayList<>();
        Long storeId = TenantContext.requireStoreId();
        specs.add((root, query, cb) -> cb.equal(root.get("store").get("id"), storeId));
        // V40. La lista de siempre muestra los vigentes; los descontinuados tienen su propio filtro.
        specs.add(criteria.discontinued()
                ? (root, query, cb) -> cb.isNotNull(root.get("discontinuedAt"))
                : (root, query, cb) -> cb.isNull(root.get("discontinuedAt")));

        if (criteria.search() != null && !criteria.search().isBlank()) {
            String term = "%" + criteria.search().toLowerCase() + "%";
            specs.add((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("name")), term),
                    cb.like(cb.lower(root.get("sku")), term),
                    cb.like(cb.lower(root.get("shortDescription")), term),
                    brandNameLike(root, cb, term),
                    // Cualquier variante, también las inactivas: en el panel se buscan para editarlas.
                    variationSkuLike(root, query, cb, term, false)
            ));
        }
        if (criteria.type() != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("productType"), criteria.type()));
        }
        if (criteria.categoryId() != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("category").get("id"), criteria.categoryId()));
        }
        if (criteria.active() != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("active"), criteria.active()));
        }
        if (criteria.featured() != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("isFeatured"), criteria.featured()));
        }
        if ("out".equals(criteria.stockStatus())) {
            specs.add(outOfStockSpec());
        } else if ("low".equals(criteria.stockStatus())) {
            specs.add(lowStockSpec());
        }
        if ("0-10000".equals(criteria.priceRange())) {
            specs.add((root, query, cb) -> cb.lessThan(root.get("price"), BigDecimal.valueOf(10000)));
        } else if ("10000-50000".equals(criteria.priceRange())) {
            specs.add((root, query, cb) -> cb.between(root.get("price"), BigDecimal.valueOf(10000), BigDecimal.valueOf(50000)));
        } else if ("50000+".equals(criteria.priceRange())) {
            specs.add((root, query, cb) -> cb.greaterThan(root.get("price"), BigDecimal.valueOf(50000)));
        }

        return specs.stream().reduce(Specification::and).orElse(null);
    }

    // La misma regla que ProductDtoMapper.inStock: un simple sin «Gestionar stock» nunca está agotado.
    private boolean isInStock(Product product) {
        if (product.getProductType() == ProductType.SIMPLE) {
            return !product.isManageStock() || product.getStock() > 0;
        }
        return product.getVariations().stream().anyMatch(v -> v.isActive() && v.getStock() > 0);
    }

    private Specification<Product> buildSpecification(ProductSearchCriteria criteria) {
        List<Specification<Product>> specs = new ArrayList<>();
        Long storeId = TenantContext.requireStoreId();
        specs.add((root, query, cb) -> cb.equal(root.get("store").get("id"), storeId));
        specs.add((root, query, cb) -> cb.isTrue(root.get("active")));

        if (criteria.search() != null && !criteria.search().isBlank()) {
            String term = "%" + criteria.search().toLowerCase() + "%";
            specs.add((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("name")), term),
                    cb.like(cb.lower(root.get("description")), term),
                    cb.like(cb.lower(root.get("sku")), term),
                    brandNameLike(root, cb, term),
                    specValueLike(root, query, cb, term),
                    variationSkuLike(root, query, cb, term, true)
            ));
        }

        if (criteria.categorySlug() != null && !criteria.categorySlug().isBlank()) {
            specs.add((root, query, cb) -> {
                var categoryJoin = root.<Product, Category>join("category");
                return cb.equal(categoryJoin.get("slug"), criteria.categorySlug());
            });
        }

        if (criteria.brandSlug() != null && !criteria.brandSlug().isBlank()) {
            specs.add((root, query, cb) -> cb.equal(root.join("brand").get("slug"), criteria.brandSlug()));
        }

        if (criteria.type() != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("productType"), criteria.type()));
        }

        if (criteria.featuredOnly()) {
            specs.add((root, query, cb) -> cb.isTrue(root.get("isFeatured")));
        }

        if (criteria.inStockOnly()) {
            specs.add((root, query, cb) -> cb.or(
                    cb.and(cb.equal(root.get("productType"), ProductType.SIMPLE),
                            cb.or(cb.isFalse(root.get("manageStock")), cb.greaterThan(root.get("stock"), 0))),
                    cb.equal(root.get("productType"), ProductType.VARIABLE)
            ));
        }

        if (criteria.newOnly()) {
            specs.add(createdWithinNewProductsDays(storeId, Instant.now()));
        }

        if (criteria.onSaleOnly()) {
            specs.add(onSaleNow(Instant.now()));
        }

        if (criteria.minPrice() != null) {
            specs.add((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("price"), criteria.minPrice()));
        }

        if (criteria.maxPrice() != null) {
            specs.add((root, query, cb) -> cb.lessThanOrEqualTo(root.get("price"), criteria.maxPrice()));
        }

        return specs.stream().reduce(Specification::and).orElse(null);
    }

    // Etapa 2 por rubro. LEFT JOIN explícito: root.get("brand").get("name") sería un join interno, y buscar por nombre
    // dejaría fuera a todo producto sin marca.
    private static Predicate brandNameLike(Root<Product> root, CriteriaBuilder cb, String term) {
        return cb.like(cb.lower(root.join("brand", JoinType.LEFT).get("name")), term);
    }

    // Con exists y no con un join, como onSaleNow: un producto con varias características o variantes que coinciden
    // saldría repetido y descuadraría la paginación.
    private static Predicate specValueLike(Root<Product> root, CriteriaQuery<?> query, CriteriaBuilder cb, String term) {
        Subquery<Long> matching = query.subquery(Long.class);
        Root<ProductSpec> spec = matching.from(ProductSpec.class);
        matching.select(spec.get("id")).where(
                cb.equal(spec.get("product"), root), cb.like(cb.lower(spec.get("value")), term));
        return cb.exists(matching);
    }

    private static Predicate variationSkuLike(Root<Product> root, CriteriaQuery<?> query, CriteriaBuilder cb, String term,
                                              boolean activeOnly) {
        Subquery<Long> matching = query.subquery(Long.class);
        Root<ProductVariation> variation = matching.from(ProductVariation.class);
        List<Predicate> conditions = new ArrayList<>(List.of(
                cb.equal(variation.get("product"), root), cb.like(cb.lower(variation.get("sku")), term)));
        if (activeOnly) {
            conditions.add(cb.isTrue(variation.get("active")));
        }
        matching.select(variation.get("id")).where(conditions.toArray(Predicate[]::new));
        return cb.exists(matching);
    }

    /**
     * «Productos nuevos» del home: los creados en los últimos «Días como nuevo» días de la tienda
     * ({@code store_settings.new_products_days}). Antes se filtraba por la columna {@code is_new}, pero el formulario
     * del panel siempre la guardaba en falso y UvoPOS no la marca, así que la sección no aparecía nunca. Las columnas
     * {@code is_new} y {@code new_until} quedan sin uso. Con 0 días o menos, ningún producto es nuevo.
     */
    private Specification<Product> createdWithinNewProductsDays(Long storeId, Instant now) {
        int days = storeSettingsRepository.findByStoreId(storeId)
                .map(StoreSettings::getNewProductsDays)
                .orElse(DEFAULT_NEW_PRODUCTS_DAYS);
        if (days <= 0) {
            return (root, query, cb) -> cb.disjunction();
        }
        Instant cutoff = now.minus(days, ChronoUnit.DAYS);
        return (root, query, cb) -> cb.greaterThanOrEqualTo(root.<Instant>get("createdAt"), cutoff);
    }

    /**
     * «Ofertas»: lo que hoy se cobra por debajo de su precio habitual. Antes bastaba {@code isOnSale}, así
     * que una oferta vencida, futura o mal configurada salía en «Ofertas» y se cobraba a precio normal.
     *
     * <ul>
     *   <li><b>Simple:</b> la misma regla que {@link EffectivePrice#of}; si cambia una, cambia la otra.</li>
     *   <li><b>Con variantes:</b> alguna variante activa con {@code compareAtPrice} sobre su precio, que es
     *       cuando la ficha tacha un precio. Va como {@code exists} y no como join para no repetir el
     *       producto por cada variante rebajada en la paginación.</li>
     * </ul>
     */
    static Specification<Product> onSaleNow(Instant now) {
        return (root, query, cb) -> {
            Predicate simple = cb.and(
                    cb.equal(root.get("productType"), ProductType.SIMPLE),
                    cb.isTrue(root.get("isOnSale")),
                    cb.greaterThan(root.<BigDecimal>get("salePrice"), BigDecimal.ZERO),
                    cb.lessThan(root.<BigDecimal>get("salePrice"), root.<BigDecimal>get("price")),
                    cb.or(cb.isNull(root.get("saleStartsAt")),
                            cb.lessThanOrEqualTo(root.<Instant>get("saleStartsAt"), now)),
                    cb.or(cb.isNull(root.get("saleEndsAt")),
                            cb.greaterThanOrEqualTo(root.<Instant>get("saleEndsAt"), now)));

            Subquery<Long> discounted = query.subquery(Long.class);
            Root<ProductVariation> variation = discounted.from(ProductVariation.class);
            discounted.select(variation.get("id")).where(
                    cb.equal(variation.get("product"), root),
                    cb.isTrue(variation.get("active")),
                    cb.greaterThan(variation.<BigDecimal>get("compareAtPrice"), variation.<BigDecimal>get("price")));
            Predicate variable = cb.and(
                    cb.equal(root.get("productType"), ProductType.VARIABLE),
                    cb.exists(discounted));

            return cb.or(simple, variable);
        };
    }
}
