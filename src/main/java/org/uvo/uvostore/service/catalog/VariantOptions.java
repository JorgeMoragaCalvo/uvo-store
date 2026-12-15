package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.ProductVariationAttribute;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Etapa 1 por rubro. El orden de los atributos y de sus valores, en un solo lugar: lo usan la ficha de la tienda
 * ({@code ProductDto.variantOptions}), el nombre de la línea de la orden, el SKU generado y los mensajes de error.
 *
 * <p>Los atributos van por nombre («Color» antes que «Talla»), porque no tienen columna de orden. Los valores van por
 * {@code sort_order}, que el comerciante ajusta en la página de atributos, y después por nombre.
 */
public final class VariantOptions {

    private VariantOptions() {
    }

    static Comparator<Attribute> attributeOrder() {
        Collator collator = collator();
        return Comparator.comparing(Attribute::getName, collator).thenComparing(Attribute::getId);
    }

    static Comparator<AttributeValue> valueOrder() {
        Collator collator = collator();
        return Comparator.comparingInt(AttributeValue::getSortOrder)
                .thenComparing(AttributeValue::getValue, collator)
                .thenComparing(AttributeValue::getId);
    }

    /** Los valores de la variante, en el orden de sus atributos. */
    static List<AttributeValue> valuesOf(ProductVariation variation) {
        Comparator<Attribute> order = attributeOrder();
        return variation.getAttributeAssignments().stream()
                .sorted(Comparator.comparing(ProductVariationAttribute::getAttribute, order))
                .map(ProductVariationAttribute::getAttributeValue)
                .toList();
    }

    /** «Color: Rojo, Talla: M», o vacío si la variante no tiene valores. */
    public static String label(ProductVariation variation) {
        return valuesOf(variation).stream()
                .map(value -> value.getAttribute().getName() + ": " + value.getValue())
                .collect(Collectors.joining(", "));
    }

    /** «Polera (Color: Rojo, Talla: M)»: el nombre de la línea de la orden y de los mensajes del panel. */
    public static String nameWithVariant(String productName, ProductVariation variation) {
        String label = label(variation);
        return label.isEmpty() ? productName : productName + " (" + label + ")";
    }

    /** Los grupos de opciones que usan las variantes dadas (la ficha pasa solo las activas). */
    static List<VariantOptionDto> of(List<ProductVariation> variations) {
        Map<Attribute, List<AttributeValue>> byAttribute = new LinkedHashMap<>();
        for (ProductVariation variation : variations) {
            for (ProductVariationAttribute link : variation.getAttributeAssignments()) {
                List<AttributeValue> values = byAttribute.computeIfAbsent(link.getAttribute(), a -> new ArrayList<>());
                if (!values.contains(link.getAttributeValue())) {
                    values.add(link.getAttributeValue());
                }
            }
        }
        Comparator<AttributeValue> valueOrder = valueOrder();
        return byAttribute.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(attributeOrder()))
                .map(entry -> {
                    Attribute attribute = entry.getKey();
                    List<VariantOptionValueDto> values = entry.getValue().stream()
                            .sorted(valueOrder)
                            .map(v -> new VariantOptionValueDto(v.getId(), v.getValue(), v.getSlug(), v.getColorHex(),
                                    v.getSortOrder()))
                            .toList();
                    return new VariantOptionDto(attribute.getId(), attribute.getName(), attribute.getSlug(),
                            attribute.getType().name().toLowerCase(Locale.ROOT), values);
                })
                .toList();
    }

    // En español «Ñandú» va después de «Nube» y no al final, y las mayúsculas no cuentan. Un Collator por orden: no es
    // seguro compartirlo entre hilos.
    private static Collator collator() {
        Collator collator = Collator.getInstance(Locale.forLanguageTag("es"));
        collator.setStrength(Collator.SECONDARY);
        return collator;
    }
}
