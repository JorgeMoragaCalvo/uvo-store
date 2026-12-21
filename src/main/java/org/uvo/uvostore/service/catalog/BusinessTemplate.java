package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.entity.catalog.enums.AttributeType;

import java.util.List;

/**
 * Etapa 4 por rubro. Lo que se sugiere a las tiendas de un rubro, tal como está en {@code rubros/<rubro>.json}.
 *
 * <p>{@code List.copyOf} rechaza una lista que falte en el archivo: se nota al arrancar, no al crear una tienda.
 *
 * @param attributes con qué se arman las variantes (Talla, Color), en el orden en que se crean
 * @param specs      nombres de características que se ofrecen al editar un producto
 * @param filters    cuáles de esas sirven de filtro en la tienda
 * @param benefits   para la portada; son promesas al comprador, así que los publica el comerciante, nunca el alta
 */
public record BusinessTemplate(List<SuggestedAttribute> attributes, List<String> specs, List<String> filters,
                               List<Benefit> benefits) {

    public BusinessTemplate {
        attributes = List.copyOf(attributes);
        specs = List.copyOf(specs);
        filters = List.copyOf(filters);
        benefits = List.copyOf(benefits);
    }

    public record SuggestedAttribute(String name, AttributeType type, List<SuggestedValue> values) {

        public SuggestedAttribute {
            values = List.copyOf(values);
        }
    }

    /** @param colorHex solo en un atributo de tipo color */
    public record SuggestedValue(String value, String colorHex) {
    }

    /** @param icon una clave de {@code frontend/src/utils/benefitIcons.ts} */
    public record Benefit(String icon, String title, String description) {
    }
}
