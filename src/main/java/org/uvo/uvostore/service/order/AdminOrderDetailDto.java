package org.uvo.uvostore.service.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record AdminOrderDetailDto(
        Long id,
        String orderNumber,
        Long customerId,
        String customerEmail,
        String customerFirstName,
        String customerLastName,
        String customerPhone,
        String status,
        String paymentStatus,
        String fulfillmentStatus,
        BigDecimal subtotal,
        BigDecimal discountAmount,
        BigDecimal shippingCost,
        BigDecimal taxAmount,
        BigDecimal total,
        String paymentMethod,
        String trackingNumber,
        String trackingUrl,
        AddressDto shippingAddress,
        AddressDto billingAddress,
        String shippingRegion,
        String shippingCommune,
        String shippingPostalCode,
        String customerNotes,
        String notes,
        List<AdminOrderItemDto> items,
        Instant createdAt,
        Instant shippedAt,
        Instant deliveredAt,
        // G4. Lo ya devuelto y de qué se compone. El panel lo necesita para proponer el saldo como
        // monto por defecto y para no ofrecer reembolsar lo que ya se devolvió.
        BigDecimal refundedAmount,
        List<OrderRefundDto> refunds,
        // GAP-03. Cobrada sin stock para alguna línea: no se despacha hasta reintentar el descuento o liberarla. Las
        // líneas que faltan llevan stockMissing.
        boolean stockShortage,
        // GAP-05. Con precios con IVA incluido el subtotal y el descuento van con IVA y taxAmount está contenido:
        // el panel lo muestra como «IVA incluido» y no como un sumando.
        boolean taxIncluded,
        // Etapa 5 por rubro. Cómo eligió recibirlo el comprador; null si la tienda no cobraba envío. Con pickup lo retira en la
        // tienda: la dirección es solo la suya, y nadie debe despachar ahí.
        String shippingMethod,
        boolean pickup,
        // V47. El día de entrega o de retiro que eligió el comprador; null si su método no lo pedía.
        LocalDate deliveryDate
) {
}
