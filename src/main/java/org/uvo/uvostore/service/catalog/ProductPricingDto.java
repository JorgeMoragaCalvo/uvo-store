package org.uvo.uvostore.service.catalog;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Ofertas desde el panel. Los precios de un producto tal como están guardados, para el formulario del
 * panel.
 *
 * <p>No sirve el {@link ProductDto}: su {@code price} es el precio <b>vigente</b>, con la oferta ya
 * aplicada (F11). Si el formulario lo cargara como precio normal, guardar un producto en oferta sin tocar
 * nada dejaría el precio de oferta como precio normal.
 */
public record ProductPricingDto(
        BigDecimal regularPrice,
        boolean onSale,
        BigDecimal salePrice,
        Integer discountPercentage,
        Instant saleStartsAt,
        Instant saleEndsAt
) {
}
