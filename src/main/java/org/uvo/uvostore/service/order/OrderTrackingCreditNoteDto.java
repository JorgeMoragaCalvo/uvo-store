package org.uvo.uvostore.service.order;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Contrato v2 §9. Una nota de crédito en el seguimiento público. Como {@link OrderTrackingDocumentDto}: sin el motivo
 * de un error, que se muestra como {@code PENDIENTE}.
 */
public record OrderTrackingCreditNoteDto(
        Long folio,
        String status,
        BigDecimal total,
        Instant issuedAt
) {
}
