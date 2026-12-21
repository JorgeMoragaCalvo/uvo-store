package org.uvo.uvostore.service.order;

import java.time.Instant;
import java.util.List;

/**
 * S12. El documento de la compra en el seguimiento público. Más estrecho que {@link OrderPosDocumentDto}: sin empresa,
 * sin id de venta y sin el motivo de un error, que es interno. Un {@code ERROR} se muestra como {@code PENDIENTE}: para
 * el comprador, la boleta todavía no está, y la empresa la está resolviendo.
 */
public record OrderTrackingDocumentDto(
        Integer type,
        Long folio,
        String status,
        Instant issuedAt,
        List<OrderTrackingCreditNoteDto> creditNotes
) {
}
