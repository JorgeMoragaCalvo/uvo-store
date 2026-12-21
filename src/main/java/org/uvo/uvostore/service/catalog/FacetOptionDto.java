package org.uvo.uvostore.service.catalog;

/**
 * Etapa 3 por rubro. Una opción de un filtro de la tienda.
 *
 * @param key      lo que va en la URL: {@code nike} en {@code ?brand=nike}, {@code m} en {@code ?attr=talla:m}
 * @param name     como se lee
 * @param colorHex solo en un atributo de color
 * @param count    cuántos productos salen al marcarla, con los demás filtros que ya están puestos
 */
public record FacetOptionDto(String key, String name, String colorHex, long count) {
}
