package org.uvo.uvostore.service.order;

import java.time.Instant;
import java.util.List;

/**
 * S12. El documento que el POS emitió por la venta web, para el panel: uno por empresa a la que se le vendió. Lleva el
 * motivo de un {@code ERROR}, que el seguimiento público no muestra ({@link OrderTrackingDocumentDto}).
 *
 * @param type         999, 39 o 41; nulo mientras el DTE está pendiente
 * @param expectedType 39 o 41 mientras {@code type} es nulo
 * @param status       {@code PENDIENTE}, {@code EMITIDO}, {@code ERROR} o {@code ANULADO}
 * @param pdfAvailable si la tienda ya trajo el PDF del POS (§6.7); se descarga con
 *                     {@code GET /api/admin/orders/{orderId}/pos-documents/{id}/pdf}
 * @param creditNotes  las notas de crédito de las reversas de esta venta (§9), por número de reversa
 */
public record OrderPosDocumentDto(
        Long id,
        Long companyId,
        Long saleId,
        Integer type,
        Integer expectedType,
        Long folio,
        String status,
        String siiStatus,
        Instant issuedAt,
        String errorMessage,
        Instant updatedAt,
        boolean pdfAvailable,
        List<OrderPosCreditNoteDto> creditNotes
) {
}
