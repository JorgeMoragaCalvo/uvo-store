package org.uvo.uvostore.service.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosDocumentFetch;
import org.uvo.uvostore.service.pos.PosIntegrationPolicy;
import org.uvo.uvostore.service.pos.PosOrderPayloadMapper;
import org.uvo.uvostore.service.pos.PosSaleDocumentPdfStore;

import java.util.Objects;
import java.util.Optional;

/**
 * S12, contrato v2 §6.7. Trae del POS el PDF del documento de una venta web y lo guarda en la base: una fila
 * {@code POS_DOCUMENT_PDF}, que encola {@code PosSaleDocumentService} al recibir un {@code sale.document} emitido o
 * anulado.
 *
 * <p>Es una lectura, así que nunca devuelve {@link OutboxResult.Outcome#UNCERTAIN}: lo que falla en la red se
 * reintenta (con la espera creciente del despachador, hasta rendirse) y lo que el POS rechaza de forma definitiva
 * queda {@code FAILED} en «Envíos fallidos».
 */
@Component
public class PosSaleDocumentPdfHandler implements OutboxHandler {

    private static final Logger log = LoggerFactory.getLogger(PosSaleDocumentPdfHandler.class);

    private final PosClient posClient;
    private final PosSaleDocumentPdfStore pdfStore;
    private final PosConnectionRepository connectionRepository;
    private final PosIntegrationPolicy policy;

    public PosSaleDocumentPdfHandler(PosClient posClient, PosSaleDocumentPdfStore pdfStore,
                                     PosConnectionRepository connectionRepository, PosIntegrationPolicy policy) {
        this.posClient = posClient;
        this.pdfStore = pdfStore;
        this.connectionRepository = connectionRepository;
        this.policy = policy;
    }

    @Override
    public OutboxType type() {
        return OutboxType.POS_DOCUMENT_PDF;
    }

    @Override
    public OutboxResult handle(OutboxMessage message) {
        if (!policy.isEnabled()) {
            return OutboxResult.skipped("La integración con el POS está apagada");
        }
        Integer version = OutboxService.saleDocumentPdfVersion(message.getDedupKey());
        if (version == null || message.getOrder() == null || message.getCompanyId() == null) {
            return OutboxResult.permanent("Fila sin orden, empresa o versión del documento");
        }
        Long orderId = message.getOrder().getId();
        Long companyId = message.getCompanyId();

        PosSaleDocumentPdfStore.Target target = pdfStore.target(orderId, companyId, version);
        if (!target.fetch()) {
            return OutboxResult.skipped(target.reason());
        }

        Optional<PosConnection> connection = connectionRepository.findByCompanyId(companyId)
                .filter(PosConnection::isActive)
                .filter(c -> Objects.equals(c.getStore().getId(), message.getStore().getId()));
        if (connection.isEmpty()) {
            return OutboxResult.retryable("La tienda no tiene una conexión activa con esa empresa");
        }

        String key = PosOrderPayloadMapper.idempotencyKey(message.getOrder().getOrderNumber(), companyId);
        PosDocumentFetch fetch = posClient.fetchSaleDocument(connection.get(), key);
        if (fetch == null) {
            return OutboxResult.retryable("Sin respuesta al pedir el PDF");
        }
        return switch (fetch.status()) {
            case OK -> {
                boolean saved = pdfStore.save(target.documentId(), version, fetch.pdf());
                if (!saved) {
                    yield OutboxResult.skipped("Mientras tanto se guardó el PDF de una versión más nueva");
                }
                log.info("PDF del documento guardado order_id={} company_id={} version={} bytes={}",
                        orderId, companyId, version, fetch.pdf().length);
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
