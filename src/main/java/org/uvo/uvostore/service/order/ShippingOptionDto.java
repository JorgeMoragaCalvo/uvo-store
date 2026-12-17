package org.uvo.uvostore.service.order;

import org.uvo.uvostore.service.shipping.ShippingOption;

import java.math.BigDecimal;

/**
 * Etapa 5 por rubro. Una forma de recibir el pedido, como la ve el comprador en el checkout.
 *
 * @param pickup se retira en la tienda; {@code description} dice dónde y cuándo.
 * @param deliveryTime null si el comerciante no puso días.
 */
public record ShippingOptionDto(Long methodId, String name, String description, boolean pickup, BigDecimal cost,
                                String deliveryTime) {

    static ShippingOptionDto of(ShippingOption option) {
        return new ShippingOptionDto(option.methodId(), option.methodName(), option.description(), option.isPickup(),
                option.cost(), option.deliveryTime());
    }
}
