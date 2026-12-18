package org.uvo.uvostore.service.order;

import org.uvo.uvostore.service.shipping.ShippingOption;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Etapa 5 por rubro. Una forma de recibir el pedido, como la ve el comprador en el checkout.
 *
 * @param pickup se retira en la tienda; {@code description} dice dónde y cuándo.
 * @param deliveryTime null si el comerciante no puso días.
 * @param deliveryDates V47. Los días que puede elegir el comprador, en orden; null si el método no pide el día. Vacía si lo pide y
 *        no queda ninguno: entonces el checkout no se puede confirmar con este método.
 */
public record ShippingOptionDto(Long methodId, String name, String description, boolean pickup, BigDecimal cost,
                                String deliveryTime, List<LocalDate> deliveryDates) {

    static ShippingOptionDto of(ShippingOption option, List<LocalDate> deliveryDates) {
        return new ShippingOptionDto(option.methodId(), option.methodName(), option.description(), option.isPickup(),
                option.cost(), option.deliveryTime(), deliveryDates);
    }
}
