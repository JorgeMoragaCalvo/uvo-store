package org.uvo.uvostore.service.catalog;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductSpec;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.ProductVariationAttribute;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.settings.StoreSettings;
import org.uvo.uvostore.repository.AttributeValueRepository;
import org.uvo.uvostore.repository.CategoryRepository;
import org.uvo.uvostore.repository.StoreSettingsRepository;
import org.uvo.uvostore.security.TenantContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Qué productos muestra la tienda para unos filtros. Lo usan el listado ({@link ProductQueryServiceImpl#search}) y los
 * conteos de cada opción ({@link ProductFacetServiceImpl}): con una sola definición, el número junto a una opción es el
 * que sale al marcarla.
 *
 * <p>Se usa en dos pasos, para que los conteos, que son varias consultas, busquen una sola vez las categorías y los
 * valores: {@link #resolve} y {@link #matching}.
 *
 * <p>La tienda se exige en el producto y no en las subconsultas de variantes y características, que ya cuelgan de él.
 * Repetirla ahí no es inocuo: después de una carga masiva, mientras PostgreSQL no tiene estadísticas, lo lleva a recorrer
 * por tienda en vez de por variante, y una consulta de 40 ms tarda 10 segundos.
 */
@Component
class StorefrontProductFilter {

    /** El mismo valor por defecto que {@link StoreSettings#getNewProductsDays()}, para una tienda sin ajustes guardados. */
    private static final int DEFAULT_NEW_PRODUCTS_DAYS = 30;

    private final CategoryRepository categoryRepository;
    private final AttributeValueRepository attributeValueRepository;
    private final StoreSettingsRepository storeSettingsRepository;

    StorefrontProductFilter(CategoryRepository categoryRepository, AttributeValueRepository attributeValueRepository,
                            StoreSettingsRepository storeSettingsRepository) {
        this.categoryRepository = categoryRepository;
        this.attributeValueRepository = attributeValueRepository;
        this.storeSettingsRepository = storeSettingsRepository;
    }

    /**
     * Los filtros con lo que hubo que buscar en la base.
     *
     * @param categoryIds la categoría elegida y sus subcategorías; {@code null} sin filtro, vacío si no existe
     * @param attributes  por slug del atributo, los valores elegidos que existen; vacío si ninguno existe, y entonces
     *                    ningún producto cumple
     * @param newness     «Productos nuevos», o {@code null} sin ese filtro
     */
    record Resolved(Long storeId, ProductSearchCriteria criteria, Set<Long> categoryIds,
                    Map<String, List<AttributeValue>> attributes, Specification<Product> newness, Instant now) {

        Resolved withoutBrands() {
            return new Resolved(storeId, criteria.withoutBrands(), categoryIds, attributes, newness, now);
        }

        Resolved withoutAttributes() {
            return new Resolved(storeId, criteria, categoryIds, Map.of(), newness, now);
        }

        Resolved withoutAttribute(String slug) {
            Map<String, List<AttributeValue>> others = new LinkedHashMap<>(attributes);
            others.remove(slug);
            return new Resolved(storeId, criteria, categoryIds, others, newness, now);
        }

        Resolved withoutSpec(String nameKey) {
            return new Resolved(storeId, criteria.withoutSpec(nameKey), categoryIds, attributes, newness, now);
        }
    }

    Resolved resolve(ProductSearchCriteria criteria) {
        Long storeId = TenantContext.requireStoreId();
        Instant now = Instant.now();
        boolean byCategory = criteria.categorySlug() != null && !criteria.categorySlug().isBlank();
        return new Resolved(storeId, criteria,
                byCategory ? categoryWithDescendants(storeId, criteria.categorySlug()) : null,
                selectedValues(storeId, criteria.attributes()),
                criteria.newOnly() ? createdWithinNewProductsDays(storeId, now) : null,
                now);
    }

    Specification<Product> matching(Resolved filter) {
        ProductSearchCriteria criteria = filter.criteria();
        List<Specification<Product>> specs = new ArrayList<>();
        specs.add((root, query, cb) -> cb.equal(root.get("store").get("id"), filter.storeId()));
        specs.add((root, query, cb) -> cb.isTrue(root.get("active")));

        if (criteria.search() != null && !criteria.search().isBlank()) {
            String term = "%" + criteria.search().toLowerCase() + "%";
            specs.add((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("name")), term),
                    cb.like(cb.lower(root.get("description")), term),
                    cb.like(cb.lower(root.get("sku")), term),
                    ProductQueryServiceImpl.brandNameLike(root, cb, term),
                    specValueLike(root, query, cb, term),
                    ProductQueryServiceImpl.variationSkuLike(root, query, cb, term, true)
            ));
        }

        if (filter.categoryIds() != null) {
            specs.add((root, query, cb) -> anyOf(root.get("category").<Long>get("id"), filter.categoryIds(), cb));
        }

        if (!criteria.brandSlugs().isEmpty()) {
            specs.add((root, query, cb) -> root.join("brand").get("slug").in(criteria.brandSlugs()));
        }

        criteria.specs().forEach((nameKey, valueKeys) ->
                specs.add((root, query, cb) -> hasSpec(root, query, cb, nameKey, valueKeys)));

        if (criteria.type() != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("productType"), criteria.type()));
        }

        if (criteria.featuredOnly()) {
            specs.add((root, query, cb) -> cb.isTrue(root.get("isFeatured")));
        }

        if (criteria.inStockOnly()) {
            specs.add(inStock());
        }

        if (filter.newness() != null) {
            specs.add(filter.newness());
        }

        if (criteria.onSaleOnly()) {
            specs.add(ProductQueryServiceImpl.onSaleNow(filter.now()));
        }

        // Con el precio que se ve en la tarjeta. Antes se comparaba el de lista: un producto de $10.000 rebajado a $7.000
        // no salía al pedir «hasta $8.000».
        if (criteria.minPrice() != null) {
            specs.add((root, query, cb) -> cb.greaterThanOrEqualTo(
                    ProductQueryServiceImpl.currentPrice(root, cb, filter.now()), criteria.minPrice()));
        }

        if (criteria.maxPrice() != null) {
            specs.add((root, query, cb) -> cb.lessThanOrEqualTo(
                    ProductQueryServiceImpl.currentPrice(root, cb, filter.now()), criteria.maxPrice()));
        }

        if (!filter.attributes().isEmpty()) {
            specs.add((root, query, cb) -> {
                Subquery<Long> matching = query.subquery(Long.class);
                Root<ProductVariation> variation = matching.from(ProductVariation.class);
                List<Predicate> conditions = variationConditions(filter, variation, query, cb);
                conditions.add(cb.equal(variation.get("product"), root));
                matching.select(variation.get("id")).where(conditions.toArray(Predicate[]::new));
                return cb.exists(matching);
            });
        }

        return specs.stream().reduce(Specification::and).orElseThrow();
    }

    /**
     * Lo que tiene que cumplir <b>una misma variante</b>: estar activa y tener todos los atributos elegidos. «Talla M» con
     * «Color Azul» no puede salir de una M roja y una S azul. Con «Solo en stock» es esa variante la que debe tener
     * unidades, y con «En oferta», la que debe estar rebajada.
     */
    List<Predicate> variationConditions(Resolved filter, From<?, ProductVariation> variation, CriteriaQuery<?> query,
                                        CriteriaBuilder cb) {
        List<Predicate> conditions = new ArrayList<>();
        conditions.add(cb.isTrue(variation.get("active")));
        if (filter.criteria().inStockOnly()) {
            conditions.add(cb.greaterThan(variation.get("stock"), 0));
        }
        if (filter.criteria().onSaleOnly()) {
            conditions.add(cb.greaterThan(variation.<BigDecimal>get("compareAtPrice"), variation.<BigDecimal>get("price")));
        }
        for (List<AttributeValue> values : filter.attributes().values()) {
            if (values.isEmpty()) {
                conditions.add(cb.disjunction());
                continue;
            }
            Subquery<Long> assigned = query.subquery(Long.class);
            Root<ProductVariationAttribute> link = assigned.from(ProductVariationAttribute.class);
            assigned.select(link.get("id")).where(
                    cb.equal(link.get("variation"), variation),
                    link.get("attributeValue").get("id").in(values.stream().map(AttributeValue::getId).toList()));
            conditions.add(cb.exists(assigned));
        }
        return conditions;
    }

    // Un simple sin «Gestionar stock» se vende sin límite; un variable necesita una variante activa con unidades. Es la
    // regla de ProductDtoMapper.inStock. Antes pasaba cualquier variable, aunque la tarjeta dijera «Agotado».
    private static Specification<Product> inStock() {
        return (root, query, cb) -> {
            Subquery<Long> withUnits = query.subquery(Long.class);
            Root<ProductVariation> variation = withUnits.from(ProductVariation.class);
            withUnits.select(variation.get("id")).where(
                    cb.equal(variation.get("product"), root), cb.isTrue(variation.get("active")),
                    cb.greaterThan(variation.get("stock"), 0));
            return cb.or(
                    cb.and(cb.equal(root.get("productType"), ProductType.SIMPLE),
                            cb.or(cb.isFalse(root.get("manageStock")), cb.greaterThan(root.get("stock"), 0))),
                    cb.and(cb.equal(root.get("productType"), ProductType.VARIABLE), cb.exists(withUnits)));
        };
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

    private static Predicate hasSpec(Root<Product> root, CriteriaQuery<?> query, CriteriaBuilder cb, String nameKey,
                                     List<String> valueKeys) {
        Subquery<Long> matching = query.subquery(Long.class);
        Root<ProductSpec> spec = matching.from(ProductSpec.class);
        matching.select(spec.get("id")).where(
                cb.equal(spec.get("product"), root),
                cb.equal(spec.get("nameKey"), nameKey),
                spec.get("valueKey").in(valueKeys));
        return cb.exists(matching);
    }

    private static Predicate anyOf(Expression<Long> id, Set<Long> ids, CriteriaBuilder cb) {
        return ids.isEmpty() ? cb.disjunction() : id.in(ids);
    }

    /**
     * La categoría y sus subcategorías activas, a cualquier profundidad: entrar a «Ropa» muestra también las «Poleras». Una
     * subcategoría inactiva corta la rama: lo que cuelga de ella tampoco se ve desde la padre.
     */
    private Set<Long> categoryWithDescendants(Long storeId, String slug) {
        Map<Long, List<CategoryRepository.CategoryNode>> children = new LinkedHashMap<>();
        Set<Long> found = new HashSet<>();
        List<Long> pending = new ArrayList<>();
        for (CategoryRepository.CategoryNode node : categoryRepository.findNodesByStoreId(storeId)) {
            if (node.getSlug().equals(slug)) {
                pending.add(node.getId());
            }
            if (node.getParentId() != null && node.getActive()) {
                children.computeIfAbsent(node.getParentId(), id -> new ArrayList<>()).add(node);
            }
        }
        while (!pending.isEmpty()) {
            Long id = pending.removeLast();
            if (found.add(id)) {
                children.getOrDefault(id, List.of()).forEach(child -> pending.add(child.getId()));
            }
        }
        return found;
    }

    private Map<String, List<AttributeValue>> selectedValues(Long storeId, Map<String, List<String>> requested) {
        if (requested.isEmpty()) {
            return Map.of();
        }
        Map<String, List<AttributeValue>> selected = new LinkedHashMap<>();
        requested.keySet().forEach(slug -> selected.put(slug, new ArrayList<>()));
        for (AttributeValue value : attributeValueRepository.findByStoreIdAndAttributeSlugs(storeId, requested.keySet())) {
            String attribute = value.getAttribute().getSlug();
            if (requested.get(attribute).contains(value.getSlug())) {
                selected.get(attribute).add(value);
            }
        }
        return selected;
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
}
