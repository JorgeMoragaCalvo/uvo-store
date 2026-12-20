package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.entity.catalog.SpecKeys;
import org.uvo.uvostore.service.BusinessException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Etapa 3 por rubro. Los filtros repetibles de la URL ({@code ?brand=nike&attr=talla:m&spec=material:algodon}), ya
 * agrupados. Lo vacío o sin «:» se ignora, como un {@code ?brand=} vacío.
 */
public record ProductFilterParams(List<String> brands, Map<String, List<String>> attributes, Map<String, List<String>> specs) {

    /** Opciones en una petición. La tienda marca unas pocas; sin tope, una URL armada a mano haría la consulta enorme. */
    static final int MAX_OPTIONS = 50;
    /** Filtros distintos en una petición: los conteos hacen una consulta más por cada uno. */
    static final int MAX_GROUPS = 20;

    public static ProductFilterParams of(String[] brand, String[] attr, String[] spec) {
        List<String> brands = new ArrayList<>();
        for (String value : orEmpty(brand)) {
            addTo(brands, value.strip());
        }
        Map<String, List<String>> attributes = new LinkedHashMap<>();
        for (String pair : orEmpty(attr)) {
            int colon = pair.indexOf(':');
            if (colon > 0) {
                addTo(attributes, slug(pair.substring(0, colon)), slug(pair.substring(colon + 1)));
            }
        }
        Map<String, List<String>> specs = new LinkedHashMap<>();
        for (String pair : orEmpty(spec)) {
            // El primer «:» separa: la clave del nombre no lo lleva, el valor sí puede («Proporción: 1:2»).
            int colon = pair.indexOf(':');
            if (colon > 0) {
                addTo(specs, SpecKeys.nameKey(pair.substring(0, colon)), SpecKeys.normalizedValue(pair.substring(colon + 1)));
            }
        }
        int options = brands.size() + count(attributes) + count(specs);
        if (options > MAX_OPTIONS || attributes.size() + specs.size() > MAX_GROUPS) {
            throw new BusinessException("Hay demasiados filtros marcados. Quita algunos e inténtalo de nuevo.");
        }
        return new ProductFilterParams(brands, attributes, specs);
    }

    private static String slug(String text) {
        return text.strip().toLowerCase(Locale.ROOT);
    }

    private static void addTo(Map<String, List<String>> groups, String group, String option) {
        if (group != null && !group.isEmpty() && !option.isEmpty()) {
            addTo(groups.computeIfAbsent(group, key -> new ArrayList<>()), option);
        }
    }

    private static void addTo(List<String> options, String option) {
        if (!option.isEmpty() && !options.contains(option)) {
            options.add(option);
        }
    }

    private static int count(Map<String, List<String>> groups) {
        return groups.values().stream().mapToInt(List::size).sum();
    }

    private static String[] orEmpty(String[] values) {
        return values == null ? new String[0] : values;
    }
}
