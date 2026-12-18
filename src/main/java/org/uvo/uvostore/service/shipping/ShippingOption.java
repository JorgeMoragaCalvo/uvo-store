package org.uvo.uvostore.service.shipping;

import org.uvo.uvostore.entity.shipping.ShippingMethod;
import org.uvo.uvostore.entity.shipping.enums.ShippingMethodType;

import java.math.BigDecimal;

/**
 * Una forma de recibir el pedido, con lo que cuesta para este carrito y esta dirección.
 *
 * @param deliveryTime el plazo que fijó el comerciante, o null si no puso días: no se promete uno que nadie configuró.
 * @param rateId F16. La {@code ShippingRate} que produjo este precio, para que la orden pueda dejar
 *        escrito con qué se cotizó. <b>Nulo en las cotizaciones de transportista</b> (Chilexpress y
 *        compañía), que no salen de la tabla de tarifas sino de una llamada en vivo: ahí el método se
 *        conoce, la tarifa no existe.
 */
public record ShippingOption(
        Long methodId, String methodName, String description, ShippingMethodType type, BigDecimal cost,
        String deliveryTime, Long rateId
) {

    /** Con {@code rateId} nulo, una cotización en vivo: no tiene una tarifa en la tabla a la que apuntar. */
    public static ShippingOption of(ShippingMethod method, BigDecimal cost, Long rateId) {
        return new ShippingOption(method.getId(), method.getName(), method.getDescription(), method.getType(), cost,
                deliveryTime(method.getMinDeliveryDays(), method.getMaxDeliveryDays()), rateId);
    }

    /** Etapa 5 por rubro. El comprador lo retira en la tienda: nadie lo despacha. */
    public boolean isPickup() {
        return type == ShippingMethodType.PICKUP;
    }

    ShippingOption withCost(BigDecimal newCost) {
        return new ShippingOption(methodId, methodName, description, type, newCost, deliveryTime, rateId);
    }

    /**
     * El plazo como lo lee el comprador. Mismo texto que {@code deliveryTime} en ShippingPolicy.tsx, para que la política de
     * envíos y el checkout digan lo mismo. Antes un retiro decía siempre «Inmediato», aunque el comerciante hubiera puesto
     * días.
     */
    static String deliveryTime(Integer min, Integer max) {
        if (max != null && max == 0) {
            return "el mismo día";
        }
        if (min != null && max != null) {
            if (!min.equals(max)) {
                return min + "-" + max + " días hábiles";
            }
            return min == 1 ? "1 día hábil" : min + " días hábiles";
        }
        if (min != null) {
            return min + "+ días hábiles";
        }
        if (max != null) {
            return "hasta " + max + " días hábiles";
        }
        return null;
    }
}
