package org.uvo.uvostore.service.order;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Contrato v2 §9. Una nota de crédito (tipo 61) que el POS emitió, o tiene en cola, por una reversa de la venta web,
 * para el panel. {@code reversalSeq} es el número de la reversa en la orden (la {@code R<n>} de su clave).
 *
 * @param status {@code PENDIENTE}, {@code EMITIDO} o {@code ERROR}
 * @param pdfAvailable si la tienda ya trajo el PDF de la nota del POS; se descarga con
 *                     {@code GET /api/admin/orders/{id}/pos-documents/{documentId}/credit-notes/{reversalSeq}/pdf}
 */
public record OrderPosCreditNoteDto(
        Long id,
        int reversalSeq,
        Long folio,
        String status,
        BigDecimal total,
        String siiStatus,
        Instant issuedAt,
        String errorMessage,
        boolean pdfAvailable
) {
}
