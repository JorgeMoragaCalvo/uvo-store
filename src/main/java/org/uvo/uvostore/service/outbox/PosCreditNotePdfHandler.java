package org.uvo.uvostore.service.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosCreditNotePdfStore;
import org.uvo.uvostore.service.pos.PosDocumentFetch;
import org.uvo.uvostore.service.pos.PosIntegrationPolicy;
import org.uvo.uvostore.service.pos.PosOrderPayloadMapper;

import java.util.Objects;
import java.util.Optional;

/**
 * Contrato v2 §9. Trae del POS el PDF de una nota de crédito emitida por una reversa de la venta web: una fila
 * {@code POS_CREDIT_NOTE_PDF}, que encola {@code PosSaleDocumentService} cuando un aviso {@code sale.document} trae la
 * nota {@code EMITIDO} con folio. Mismas reglas que {@link PosSaleDocumentPdfHandler}: es una lectura, nunca incierta.
 */
@Component
public class PosCreditNotePdfHandler implements OutboxHandler {

    private static final Logger log = LoggerFactory.getLogger(PosCreditNotePdfHandler.class);

    private final PosClient posClient;
    private final PosCreditNotePdfStore pdfStore;
    private final PosConnectionRepository connectionRepository;
    private final PosIntegrationPolicy policy;

    public PosCreditNotePdfHandler(PosClient posClient, PosCreditNotePdfStore pdfStore,
                                   PosConnectionRepository connectionRepository, PosIntegrationPolicy policy) {
        this.posClient = posClient;
        this.pdfStore = pdfStore;
        this.connectionRepository = connectionRepository;
        this.policy = policy;
    }

    @Override
    public OutboxType type() {
        return OutboxType.POS_CREDIT_NOTE_PDF;
    }

    @Override
    public OutboxResult handle(OutboxMessage message) {
        if (!policy.isEnabled()) {
            return OutboxResult.skipped("La integración con el POS está apagada");
        }
        long[] target = OutboxService.creditNotePdfTarget(message.getDedupKey());
        if (target == null || message.getOrder() == null || message.getCompanyId() == null) {
            return OutboxResult.permanent("Fila sin orden, empresa, reversa o folio");
        }
        int reversalSeq = (int) target[0];
        long folio = target[1];
        Long orderId = message.getOrder().getId();
        Long companyId = message.getCompanyId();

        PosCreditNotePdfStore.Target found = pdfStore.target(orderId, companyId, reversalSeq, folio);
        if (!found.fetch()) {
            return OutboxResult.skipped(found.reason());
        }

        Optional<PosConnection> connection = connectionRepository.findByCompanyId(companyId)
                .filter(PosConnection::isActive)
                .filter(c -> Objects.equals(c.getStore().getId(), message.getStore().getId()));
        if (connection.isEmpty()) {
            return OutboxResult.retryable("La tienda no tiene una conexión activa con esa empresa");
        }

        String saleKey = PosOrderPayloadMapper.idempotencyKey(message.getOrder().getOrderNumber(), companyId);
        PosDocumentFetch fetch = posClient.fetchCreditNoteDocument(connection.get(), saleKey,
                saleKey + ":R" + reversalSeq);
        if (fetch == null) {
            return OutboxResult.retryable("Sin respuesta al pedir el PDF");
        }
        return switch (fetch.status()) {
            case OK -> {
                pdfStore.save(found.documentId(), reversalSeq, folio, fetch.pdf());
                log.info("PDF de la nota de crédito guardado order_id={} company_id={} reversa={} folio={} bytes={}",
                        orderId, companyId, reversalSeq, folio, fetch.pdf().length);
                yield OutboxResult.delivered(null);
            }
            case NOT_ISSUED, RETRYABLE -> OutboxResult.retryable(fetch.detail(), fetch.retryAfter());
            case NOT_FOUND, REJECTED -> OutboxResult.permanent(fetch.detail());
        };
    }

    /** Una huérfana en vuelo (el proceso murió pidiendo el PDF): pedirlo otra vez no tiene efectos. */
    @Override
    public OutboxResult resolveUncertain(OutboxMessage message, String detail) {
        return OutboxResult.retryable(detail + " — es una lectura; se vuelve a pedir");
    }
}
