package org.uvo.uvostore.service.catalog;

/**
 * Etapa 3 por rubro. Una característica en la página «Filtros» del panel.
 *
 * @param productsCount cuántos productos la tienen, sin contar los descontinuados
 * @param valuesCount   con cuántos valores distintos que sirven de opción; 0 si todos son textos largos
 * @param enabled       si la tienda la muestra como filtro. Las activas vienen primero, en su orden
 */
public record SpecFilterDto(String key, String name, long productsCount, long valuesCount, boolean enabled) {
}
