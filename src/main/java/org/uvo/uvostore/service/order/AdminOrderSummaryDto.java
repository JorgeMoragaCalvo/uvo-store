package org.uvo.uvostore.service.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * @param stockShortage GAP-03. Cobrada sin stock para alguna línea y con el despacho bloqueado.
 * @param deliveryDate V47. El día de entrega o de retiro que eligió el comprador; null si su método no lo pedía.
 */
public record AdminOrderSummaryDto(
        Long id, String orderNumber, String customerEmail, String customerFirstName, String customerLastName,
        String status, String paymentStatus, String fulfillmentStatus, BigDecimal total, int itemsCount, Instant createdAt,
        boolean stockShortage, LocalDate deliveryDate
) {
}
