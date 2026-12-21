package org.uvo.uvostore.service.pos;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * S12, contrato v2 §8.3. El aviso {@code sale.document}, ya sin el sobre. {@code companyId} es el de la conexión que
 * firmó (F01), nunca el del cuerpo. Los campos del documento llegan tal cual; los valida
 * {@link PosSaleDocumentService}.
 */
public record SaleDocumentPayload(
        Long companyId,
        String idempotencyKey,
        Long saleId,
        Integer documentVersion,
        Integer type,
        Integer expectedType,
        Long folio,
        String status,
        String siiStatus,
        OffsetDateTime issuedAt,
        String error,
        List<CreditNote> creditNotes
) {

    public SaleDocumentPayload {
        creditNotes = creditNotes == null ? List.of() : List.copyOf(creditNotes);
    }

    /** Sin notas de crédito: un aviso de una venta que no tuvo reversas con documento. */
    public SaleDocumentPayload(Long companyId, String idempotencyKey, Long saleId, Integer documentVersion, Integer type,
                               Integer expectedType, Long folio, String status, String siiStatus,
                               OffsetDateTime issuedAt, String error) {
        this(companyId, idempotencyKey, saleId, documentVersion, type, expectedType, folio, status, siiStatus, issuedAt,
                error, List.of());
    }

    /**
     * Contrato v2 §9: una nota de crédito de una reversa de la venta, como llega en {@code credit_notes[]}.
     * {@code reversalKey} es la clave que la tienda le dio a la reversa ({@code <venta>:R<n>}).
     */
    public record CreditNote(String reversalKey, Integer type, Long folio, String status, Long total,
                             String siiStatus, OffsetDateTime issuedAt, String error) {
    }
}
