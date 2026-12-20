package org.uvo.uvostore.service.catalog;

import java.util.List;

/**
 * Etapa 1 por rubro. Un grupo de opciones de la ficha («Color», «Talla») con los valores que usan las variantes
 * activas del producto, en el orden de {@link VariantOptions}. {@code type} es {@code select}, {@code button} o
 * {@code swatch}, y decide cómo los dibuja la tienda.
 */
public record VariantOptionDto(Long id, String name, String slug, String type, List<VariantOptionValueDto> values) {
}
