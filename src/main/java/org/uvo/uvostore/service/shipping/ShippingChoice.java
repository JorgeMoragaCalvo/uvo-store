package org.uvo.uvostore.service.shipping;

import org.uvo.uvostore.service.Money;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Etapa 5 por rubro. Las formas de recibir un pedido que se le ofrecen al comprador y la que se le aplica.
 *
 * <p>Antes se aplicaba la más barata sin decir cuál. Con despacho a $3.990 y retiro gratis en la misma zona, todos los pedidos
 * salían como retiro, y ni el comprador ni el comerciante lo sabían.
 *
 * @param options la primera es la que viene marcada. Su costo es el que se cobra: entero y con el envío gratis ya aplicado.
 * @param applied la elegida, o la primera si no se eligió o si la elegida ya no se ofrece; null si no hay ninguna. Quien no
 *        pueda aceptar ese cambio (el checkout) compara su {@code methodId} con el pedido.
 */
public record ShippingChoice(List<ShippingOption> options, ShippingOption applied) {

    /** La tienda no cobra envío, o no llega a esa dirección. */
    public static final ShippingChoice NONE = new ShippingChoice(List.of(), null);

    /**
     * @param available en el orden de {@link ShippingRateService#getAvailableOptions}: los despachos antes que los retiros y,
     *        dentro de cada grupo, el más barato primero. Por eso, sin elección, se aplica el despacho más barato, y un retiro
     *        solo si no hay otra cosa: quien no toca nada recibe el pedido en su dirección.
     * @param pickupOnly el carrito lleva un producto que no se despacha: quedan solo los retiros, para todo el pedido.
     * @param freeShipping alcanzó el envío gratis de la configuración general. Solo vale para la opción que viene marcada: las
     *        demás cobran su tarifa, para que un despacho exprés no salga gratis sin que el comerciante lo quiera.
     */
    public static ShippingChoice of(List<ShippingOption> available, Long requestedMethodId, boolean pickupOnly,
                                    boolean freeShipping) {
        // F06: la tarifa por peso y las cotizaciones de los transportistas pueden traer decimales.
        List<ShippingOption> options = available.stream()
                .filter(option -> !pickupOnly || option.isPickup())
                .map(option -> option.withCost(Money.round(option.cost())))
                .toList();
        if (options.isEmpty()) {
            return NONE;
        }
        ShippingOption byDefault = options.getFirst();
        if (freeShipping) {
            options = options.stream()
                    .map(option -> option == byDefault ? option.withCost(BigDecimal.ZERO) : option)
                    .toList();
        }
        ShippingOption applied = options.stream()
                .filter(option -> Objects.equals(option.methodId(), requestedMethodId))
                .findFirst().orElse(options.getFirst());
        return new ShippingChoice(options, applied);
    }
}
