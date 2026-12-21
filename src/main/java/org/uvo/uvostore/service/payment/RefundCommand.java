package org.uvo.uvostore.service.payment;

import org.uvo.uvostore.entity.order.OrderRefund;

import java.math.BigDecimal;
import java.util.List;

/**
 * G4. Lo que hace falta para devolver dinero.
 *
 * @param orderId la orden a reembolsar.
 * @param amount cuánto devolver. <b>Null significa "todo lo que quede"</b>, que es el caso normal:
 *        así el llamador no tiene que calcular el saldo —ni acertar— para un reembolso total.
 * @param reason por qué. Obligatorio en el reembolso externo, donde es lo único que explica por qué
 *        la base dice una cosa distinta de lo que este sistema hizo.
 * @param lines S7. Qué productos se devuelven (línea de la orden y unidades). Con líneas o con envío el monto lo
 *        calcula el servidor: {@code amount}, si viene, tiene que coincidir. Nulo o vacío y sin envío: reembolso solo
 *        por monto, que no se informa al POS salvo que cierre la orden.
 * @param returnShipping S7. Se devuelve también lo que queda del envío.
 * @param restock S7. La mercadería de esas líneas vuelve a bodega.
 * @param userId quién lo pidió. Se guarda con el reembolso porque devolver dinero es justo lo que
 *        hay que poder atribuir. Desde PROD-18 también queda en {@code audit_events} (el actor lo toma
 *        {@code AuditTrail} del contexto de seguridad); la columna de {@code order_refunds} sigue siendo
 *        la que dice de quién es cada fila del reembolso.
 */
public record RefundCommand(Long orderId, BigDecimal amount, String reason, Long userId,
                            List<OrderRefund.ReturnLine> lines, boolean returnShipping, boolean restock) {

    public RefundCommand(Long orderId, BigDecimal amount, String reason, Long userId) {
        this(orderId, amount, reason, userId, null, false, false);
    }

    /** Devuelve productos o envío (y no solo dinero). */
    public boolean returnsGoods() {
        return (lines != null && !lines.isEmpty()) || returnShipping;
    }
}
