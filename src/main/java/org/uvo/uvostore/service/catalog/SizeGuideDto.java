package org.uvo.uvostore.service.catalog;

/**
 * Etapa 5 por rubro. La guía de tallas que se muestra en la ficha.
 *
 * @param image la URL de la imagen; nunca es null
 * @param text  las indicaciones del comerciante, o null
 */
public record SizeGuideDto(String image, String text) {
}
