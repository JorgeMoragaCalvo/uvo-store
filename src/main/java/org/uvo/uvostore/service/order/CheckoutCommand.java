package org.uvo.uvostore.service.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record CheckoutCommand(
        String customerEmail,
        String customerFirstName,
        String customerLastName,
        String customerPhone,
        CheckoutAddressCommand shippingAddress,
        String region,
        String commune,
        List<CartLineCommand> lines,
        String couponCode,
        String paymentMethod,
        String customerNotes,
        // GAP-07: el total que el comprador vio, o null si el cliente no lo manda.
        BigDecimal expectedTotal,
        // Etapa 5 por rubro: el envío elegido, o null si el cliente no lo manda.
        Long shippingMethodId,
        // V47: el día de entrega o de retiro. Obligatorio si el método lo pide; si no, se ignora.
        LocalDate deliveryDate,
        // S12: el RUT para la boleta, tal como lo escribió el comprador; null o en blanco = consumidor final.
        String buyerTaxId
) {
}
