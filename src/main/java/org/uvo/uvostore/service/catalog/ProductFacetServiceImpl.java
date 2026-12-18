package org.uvo.uvostore.service.catalog;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Nulls;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.hibernate.query.SortDirection;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.entity.catalog.Brand;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductSpec;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.ProductVariationAttribute;
import org.uvo.uvostore.entity.catalog.SpecFilter;
import org.uvo.uvostore.repository.AttributeValueRepository;
import org.uvo.uvostore.repository.BrandRepository;
import org.uvo.uvostore.repository.ProductSpecRepository;
import org.uvo.uvostore.repository.SpecFilterRepository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Etapa 3 por rubro. Cuántos productos hay en cada opción de los filtros.
 *
 * <p>Cada filtro se cuenta con todos los demás aplicados, pero sin el propio: con «Nike» marcada se sigue viendo cuántos
 * hay de «Adidas», porque marcarla los suma. Por eso hay una consulta por cada tipo de filtro, y una más por cada uno con
 * algo marcado. Cuántas son no depende de la cantidad de productos.
 *
 * <p>Una opción marcada siempre viene, aunque quede en 0: si no, no habría cómo quitarla.
 */
@Service
public class ProductFacetServiceImpl implements ProductFacetService {

    /** Más opciones no caben en una lista que alguien lea. Quedan las marcadas y las que tienen más productos. */
    static final int MAX_OPTIONS = 100;

    private final StorefrontProductFilter storefrontFilter;
    private final EntityManager entityManager;
    private final BrandRepository brandRepository;
    private final AttributeValueRepository attributeValueRepository;
    private final ProductSpecRepository productSpecRepository;
    private final SpecFilterRepository specFilterRepository;

    ProductFacetServiceImpl(StorefrontProductFilter storefrontFilter, EntityManager entityManager,
                            BrandRepository brandRepository, AttributeValueRepository attributeValueRepository,
                            ProductSpecRepository productSpecRepository, SpecFilterRepository specFilterRepository) {
        this.storefrontFilter = storefrontFilter;
        this.entityManager = entityManager;
        this.brandRepository = brandRepository;
        this.attributeValueRepository = attributeValueRepository;
        this.productSpecRepository = productSpecRepository;
        this.specFilterRepository = specFilterRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public ProductFacetsDto facets(ProductSearchCriteria criteria) {
        StorefrontProductFilter.Resolved filter = storefrontFilter.resolve(criteria);
        return new ProductFacetsDto(brands(filter), attributes(filter), specs(filter));
    }

    // --- marca ---------------------------------------------------------------------------------------

    private List<FacetOptionDto> brands(StorefrontProductFilter.Resolved filter) {
        HibernateCriteriaBuilder cb = criteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<Product> product = query.from(Product.class);
        Join<Product, Brand> brand = product.join("brand");
        query.multiselect(brand.get("slug"), brand.get("name"), cb.countDistinct(product.get("id")))
                .where(storefrontFilter.matching(filter.withoutBrands()).toPredicate(product, query, cb))
                .groupBy(brand.get("slug"), brand.get("name"));

        Map<String, FacetOptionDto> options = new HashMap<>();
        for (Tuple row : entityManager.createQuery(query).getResultList()) {
            String slug = row.get(0, String.class);
            options.put(slug, new FacetOptionDto(slug, row.get(1, String.class), null, row.get(2, Long.class)));
        }
        List<String> selected = filter.criteria().brandSlugs();
        List<String> missing = selected.stream().filter(slug -> !options.containsKey(slug)).toList();
        if (!missing.isEmpty()) {
            brandRepository.findByStoreIdAndSlugIn(filter.storeId(), missing).forEach(found ->
                    options.put(found.getSlug(), new FacetOptionDto(found.getSlug(), found.getName(), null, 0)));
        }
        return byName(options.values(), selected);
    }

    // --- atributos -----------------------------------------------------------------------------------

    private List<FacetGroupDto> attributes(StorefrontProductFilter.Resolved filter) {
        Set<String> selectedAttributes = filter.attributes().keySet();
        Map<Long, Long> counts = new HashMap<>(countValues(filter, selectedAttributes, null));
        selectedAttributes.forEach(slug -> counts.putAll(countValues(filter.withoutAttribute(slug), Set.of(), slug)));

        Set<Long> selected = new HashSet<>();
        filter.attributes().values().forEach(values -> values.forEach(value -> selected.add(value.getId())));
        Set<Long> ids = new HashSet<>(counts.keySet());
        ids.addAll(selected);
        if (ids.isEmpty()) {
            return List.of();
        }

        Map<Attribute, List<AttributeValue>> byAttribute = new TreeMap<>(VariantOptions.attributeOrder());
        for (AttributeValue value : attributeValueRepository.findWithAttributeByStoreIdAndIds(filter.storeId(), ids)) {
            byAttribute.computeIfAbsent(value.getAttribute(), attribute -> new ArrayList<>()).add(value);
        }
        Comparator<AttributeValue> valueOrder = VariantOptions.valueOrder();
        Comparator<AttributeValue> mostUsedFirst = Comparator
                .comparing((AttributeValue value) -> !selected.contains(value.getId()))
                .thenComparing(value -> counts.getOrDefault(value.getId(), 0L), Comparator.reverseOrder())
                .thenComparing(valueOrder);
        List<FacetGroupDto> groups = new ArrayList<>();
        byAttribute.forEach((attribute, values) -> groups.add(new FacetGroupDto(
                attribute.getSlug(), attribute.getName(), attribute.getType().name().toLowerCase(Locale.ROOT),
                values.stream().sorted(mostUsedFirst).limit(MAX_OPTIONS).sorted(valueOrder)
                        .map(value -> new FacetOptionDto(value.getSlug(), value.getValue(), value.getColorHex(),
                                counts.getOrDefault(value.getId(), 0L)))
                        .toList())));
        return groups;
    }

    /**
     * Productos por valor de atributo. La variante que aporta el valor es la misma que cumple los demás atributos
     * elegidos, el stock y la oferta, igual que en el listado.
     *
     * @param except atributos que no se cuentan aquí: los que tienen algo marcado llevan su propia consulta
     * @param only   el único atributo que se cuenta, o {@code null} para todos los que no estén en {@code except}
     */
    private Map<Long, Long> countValues(StorefrontProductFilter.Resolved filter, Set<String> except, String only) {
        HibernateCriteriaBuilder cb = criteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<Product> product = query.from(Product.class);
        Join<Product, ProductVariation> variation = product.join("variations");
        Join<ProductVariation, ProductVariationAttribute> link = variation.join("attributeAssignments");
        Expression<Long> valueId = link.get("attributeValue").get("id");

        List<Predicate> conditions = storefrontFilter.variationConditions(filter, variation, query, cb);
        // Sin los atributos: ya los exige esta misma variante, en la línea de arriba.
        conditions.add(storefrontFilter.matching(filter.withoutAttributes()).toPredicate(product, query, cb));
        if (only != null) {
            conditions.add(cb.equal(link.get("attribute").get("slug"), only));
        } else if (!except.isEmpty()) {
            conditions.add(cb.not(link.get("attribute").get("slug").in(except)));
        }
        query.multiselect(valueId, cb.countDistinct(product.get("id")))
                .where(conditions.toArray(Predicate[]::new))
                .groupBy(valueId);

        Map<Long, Long> counts = new HashMap<>();
        entityManager.createQuery(query).getResultList()
                .forEach(row -> counts.put(row.get(0, Long.class), row.get(1, Long.class)));
        return counts;
    }

    // --- características -------------------------------------------------------------------------------

    private List<FacetGroupDto> specs(StorefrontProductFilter.Resolved filter) {
        Map<String, List<String>> selected = filter.criteria().specs();
        Map<String, String> names = new LinkedHashMap<>();
        for (SpecFilter enabled : specFilterRepository.findByStoreIdOrderBySortOrderAsc(filter.storeId())) {
            names.put(enabled.getNameKey(), enabled.getName());
        }
        // Una característica que el comerciante apagó y sigue en un enlace antiguo filtra igual, así que se muestra
        // mientras esté marcada.
        Set<String> keys = new LinkedHashSet<>(names.keySet());
        keys.addAll(selected.keySet());

        Map<String, Map<String, FacetOptionDto>> options = new HashMap<>();
        Set<String> unselected = new LinkedHashSet<>(keys);
        unselected.removeAll(selected.keySet());
        if (!unselected.isEmpty()) {
            countSpecs(filter, unselected, options);
        }
        selected.forEach((nameKey, valueKeys) -> {
            countSpecs(filter.withoutSpec(nameKey), Set.of(nameKey), options);
            Map<String, FacetOptionDto> found = options.computeIfAbsent(nameKey, key -> new HashMap<>());
            if (!names.containsKey(nameKey) || !found.keySet().containsAll(valueKeys)) {
                productSpecRepository.findLabels(filter.storeId(), nameKey, valueKeys).forEach(label -> {
                    names.putIfAbsent(nameKey, label.getName());
                    found.putIfAbsent(label.getValueKey(),
                            new FacetOptionDto(label.getValueKey(), label.getValue(), null, 0));
                });
            }
        });

        return keys.stream()
                .filter(key -> names.containsKey(key) && !options.getOrDefault(key, Map.of()).isEmpty())
                .map(key -> new FacetGroupDto(key, names.get(key), null,
                        byName(options.get(key).values(), selected.getOrDefault(key, List.of()))))
                .toList();
    }

    private void countSpecs(StorefrontProductFilter.Resolved filter, Collection<String> nameKeys,
                            Map<String, Map<String, FacetOptionDto>> options) {
        HibernateCriteriaBuilder cb = criteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<Product> product = query.from(Product.class);
        Join<Product, ProductSpec> spec = product.join("specs");
        // mode(): de las formas de escribir el mismo valor («Algodón», «ALGODÓN»), la más usada.
        query.multiselect(spec.get("nameKey"), spec.get("valueKey"),
                        cb.mode(spec.<String>get("value"), SortDirection.ASCENDING, Nulls.NONE),
                        cb.countDistinct(product.get("id")))
                .where(storefrontFilter.matching(filter).toPredicate(product, query, cb),
                        spec.get("nameKey").in(nameKeys),
                        cb.isNotNull(spec.get("valueKey")))
                .groupBy(spec.get("nameKey"), spec.get("valueKey"));
        for (Tuple row : entityManager.createQuery(query).getResultList()) {
            String valueKey = row.get(1, String.class);
            options.computeIfAbsent(row.get(0, String.class), key -> new HashMap<>())
                    .put(valueKey, new FacetOptionDto(valueKey, row.get(2, String.class), null, row.get(3, Long.class)));
        }
    }

    // --- comunes ---------------------------------------------------------------------------------------

    private static List<FacetOptionDto> byName(Collection<FacetOptionDto> options, List<String> selected) {
        Comparator<FacetOptionDto> byName = Comparator.comparing(FacetOptionDto::name, new NaturalOrder());
        return options.stream()
                .sorted(Comparator.comparing((FacetOptionDto option) -> !selected.contains(option.key()))
                        .thenComparing(FacetOptionDto::count, Comparator.reverseOrder())
                        .thenComparing(byName))
                .limit(MAX_OPTIONS)
                .sorted(byName)
                .toList();
    }

    private HibernateCriteriaBuilder criteriaBuilder() {
        return (HibernateCriteriaBuilder) entityManager.getCriteriaBuilder();
    }
}
