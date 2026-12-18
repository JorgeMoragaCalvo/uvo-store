package org.uvo.uvostore.service.catalog;

import java.util.List;

/**
 * Etapa 3 por rubro. Un filtro de la tienda (Talla, Material) con sus opciones.
 *
 * @param key  lo que va antes de «:» en la URL: {@code talla} en {@code ?attr=talla:m}
 * @param type cómo se elige el atributo en la ficha ({@code select}, {@code button} o {@code swatch}); {@code null} en
 *             una característica
 */
public record FacetGroupDto(String key, String name, String type, List<FacetOptionDto> options) {
}
