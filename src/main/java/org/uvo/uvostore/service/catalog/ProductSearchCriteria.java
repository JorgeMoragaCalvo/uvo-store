package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.entity.catalog.enums.ProductType;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lo que pide la tienda. Etapa 3 por rubro: {@code brandSlugs}, {@code attributes} (slug del atributo → slugs de sus
 * valores) y {@code specs} (clave del nombre → claves de sus valores) admiten varias opciones. Dentro de un filtro se
 * combinan con «o»; entre filtros, con «y». Los arma {@link ProductFilterParams}.
 */
public record ProductSearchCriteria(
        String search,
        String categorySlug,
        List<String> brandSlugs,
        Map<String, List<String>> attributes,
        Map<String, List<String>> specs,
        ProductType type,
        boolean featuredOnly,
        boolean inStockOnly,
        boolean newOnly,
        boolean onSaleOnly,
        BigDecimal minPrice,
        BigDecimal maxPrice
) {

    ProductSearchCriteria withoutBrands() {
        return new ProductSearchCriteria(search, categorySlug, List.of(), attributes, specs, type, featuredOnly,
                inStockOnly, newOnly, onSaleOnly, minPrice, maxPrice);
    }

    ProductSearchCriteria withoutSpec(String nameKey) {
        Map<String, List<String>> others = new LinkedHashMap<>(specs);
        others.remove(nameKey);
        return new ProductSearchCriteria(search, categorySlug, brandSlugs, attributes, others, type, featuredOnly,
                inStockOnly, newOnly, onSaleOnly, minPrice, maxPrice);
    }
}
