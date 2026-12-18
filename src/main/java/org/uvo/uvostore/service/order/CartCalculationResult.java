package org.uvo.uvostore.service.order;

import java.math.BigDecimal;
import java.util.List;

public record CartCalculationResult(
        BigDecimal subtotalWithoutTax,
        BigDecimal subtotalWithTax,
        BigDecimal shippingCost,
        BigDecimal taxAmount,
        BigDecimal discountAmount,
        BigDecimal total,
        boolean pricesIncludeTax,
        BigDecimal taxRate,
        BigDecimal freeShippingThreshold,
        boolean shippingEnabled,
        // A7. shippingAvailable=false means the store ships but doesn't reach this region/commune —
        // the storefront must render that as "no delivery here", never as free shipping.
        // couponApplied=false alongside a non-empty code entered means the code was rejected.
        boolean shippingAvailable,
        boolean couponApplied,
        // Etapa 5 por rubro. Cómo se puede recibir el pedido, con el costo de cada forma; la primera es la que viene marcada.
        // Vacía sin destino, sin cobertura o con el envío apagado.
        List<ShippingOptionDto> shippingOptions,
        // La que se aplicó en `shippingCost`: la pedida, o la marcada si no se pidió o ya no se ofrece. Es la que el checkout
        // tiene que mandar.
        Long shippingMethodId,
        // Los productos del carrito que solo se retiran en tienda (ids de producto, también para una variante).
        List<Long> pickupOnlyProductIds
) {
}
