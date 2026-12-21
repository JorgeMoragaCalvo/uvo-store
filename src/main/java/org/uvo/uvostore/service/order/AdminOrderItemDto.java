package org.uvo.uvostore.service.order;

import java.math.BigDecimal;

/**
 * @param stockMissing GAP-03. La línea no se pudo descontar al confirmar el pago y la orden sigue bloqueada por eso.
 *                     Siempre false si la orden no está marcada, aunque la línea no lleve stock (manageStock=false).
 * @param refundableQuantity S7. Unidades que quedan por devolver (las demás ya pasaron por un reembolso o una
 *                           cancelación).
 * @param refundableAmount   S7. Lo que el comprador pagó por esas unidades, IVA incluido: lo que se le devuelve si
 *                           se devuelven todas. Una parte se lleva su proporción redondeada.
 */
public record AdminOrderItemDto(
        Long id, Long productId, String productName, String productSku, Long variationId,
        int quantity, BigDecimal price, BigDecimal subtotal, boolean stockMissing,
        int refundableQuantity, BigDecimal refundableAmount
) {
}
