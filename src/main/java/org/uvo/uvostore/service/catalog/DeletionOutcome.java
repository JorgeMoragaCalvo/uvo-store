package org.uvo.uvostore.service.catalog;

/**
 * V40. Qué hizo «Eliminar» con un producto o una categoría.
 *
 * <p>{@code DELETED}: nadie lo usaba y se borró de verdad. {@code DISCONTINUED}: tenía historial (ventas, vínculo
 * con el POS, productos descontinuados) y se descontinuó: sigue en la base, inactivo, fuera de la tienda y de la
 * lista del panel, y se puede restaurar.
 */
public enum DeletionOutcome {
    DELETED,
    DISCONTINUED
}
