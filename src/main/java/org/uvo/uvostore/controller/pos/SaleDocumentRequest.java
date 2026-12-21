package org.uvo.uvostore.controller.pos;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * S12, contrato v2 §5 y §8.3: el aviso {@code sale.document} de AlfozAPI. A diferencia de los avisos de la v1, viaja
 * en snake_case. {@code company_id} solo se registra: la empresa es la de la llave (F01).
 */
public record SaleDocumentRequest(
        @NotBlank String event,
        @JsonProperty("event_id") String eventId,
        @JsonProperty("company_id") Long companyId,
        @JsonProperty("occurred_at") OffsetDateTime occurredAt,
        @NotNull(message = "Falta data") @Valid Data data
) {

    public record Data(
            @JsonProperty("idempotency_key") @NotBlank(message = "Falta idempotency_key") String idempotencyKey,
            @JsonProperty("sale_id") Long saleId,
            @JsonProperty("document_version") @NotNull(message = "Falta document_version") Integer documentVersion,
            @NotNull(message = "Falta document") Document document,
            // Contrato v2 §9: las notas de crédito de las reversas, siempre la lista completa. Ausente = ninguna.
            @JsonProperty("credit_notes") List<CreditNote> creditNotes
    ) {
    }

    public record CreditNote(
            @JsonProperty("reversal_key") String reversalKey,
            Integer tipo,
            Long folio,
            String estado,
            Long total,
            @JsonProperty("estado_sii") String estadoSii,
            @JsonProperty("emitido_at") OffsetDateTime emitidoAt,
            String error
    ) {
    }

    public record Document(
            Integer tipo,
            @JsonProperty("tipo_previsto") Integer tipoPrevisto,
            Long folio,
            String estado,
            @JsonProperty("estado_sii") String estadoSii,
            @JsonProperty("emitido_at") OffsetDateTime emitidoAt,
            String error
    ) {
    }
}
