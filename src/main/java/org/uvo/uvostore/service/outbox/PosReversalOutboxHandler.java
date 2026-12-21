package org.uvo.uvostore.service.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.service.order.OrderReversalService;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosDelivery;
import org.uvo.uvostore.service.pos.PosIntegrationPolicy;
import org.uvo.uvostore.service.pos.PosOrderPayloadMapper;

import java.util.Objects;
import java.util.Optional;

/**
 * S7, contrato v2 §9. Manda al POS la reversa de una venta web: una fila {@code POS_REVERSAL}, que encola
 * {@code OrderReversalService} con el cuerpo ya fijado al reembolsar o cancelar.
 *
 * <p><b>Nunca antes que la venta.</b> Va por el canal de la venta y además comprueba su fila: con la venta entregada
 * sale; pendiente, en vuelo o fallida, espera (el POS respondería {@code 404 NOT_PROCESSED}); omitida (la orden se
 * deshizo antes de que la venta saliera), no hay nada que revertir.
 *
 * <p><b>Reintentable.</b> La v2 deduplica por {@code reversal_key}, así que reenviar los mismos bytes no repite la
 * devolución: una respuesta perdida o un 5xx se reintenta en vez de quedar incierto, hasta rendirse. Un rechazo (422,
 * 409 {@code IDEMPOTENCY_CONFLICT}, 401/403) queda {@code FAILED} en «Envíos fallidos».
 */
@Component
public class PosReversalOutboxHandler implements OutboxHandler {

    private static final Logger log = LoggerFactory.getLogger(PosReversalOutboxHandler.class);

    private final PosClient posClient;
    private final OutboxMessageRepository outboxRepository;
    private final PosConnectionRepository connectionRepository;
    private final PosIntegrationPolicy policy;

    public PosReversalOutboxHandler(PosClient posClient, OutboxMessageRepository outboxRepository,
                                    PosConnectionRepository connectionRepository, PosIntegrationPolicy policy) {
        this.posClient = posClient;
        this.outboxRepository = outboxRepository;
        this.connectionRepository = connectionRepository;
        this.policy = policy;
    }

    @Override
    public OutboxType type() {
        return OutboxType.POS_REVERSAL;
    }

    @Override
    public OutboxResult handle(OutboxMessage message) {
        if (!policy.isEnabled()) {
            return OutboxResult.skipped("La integración con el POS está apagada");
        }
        Integer seq = OrderReversalService.reversalSeq(message.getDedupKey());
        if (seq == null || message.getOrder() == null || message.getCompanyId() == null || message.getPayload() == null) {
            return OutboxResult.permanent("Fila sin orden, empresa, número de reversa o cuerpo");
        }
        Long companyId = message.getCompanyId();
        String saleKey = PosOrderPayloadMapper.idempotencyKey(message.getOrder().getOrderNumber(), companyId);

        Optional<OutboxMessage> sale = outboxRepository.findByStoreIdAndDedupKey(message.getStore().getId(),
                OutboxService.posOrderDedupKey(saleKey));
        if (sale.isEmpty()) {
            return OutboxResult.skipped("La orden no tiene una venta para esta empresa");
        }
        switch (sale.get().getStatus()) {
            case SKIPPED -> {
                return OutboxResult.skipped("La venta no se registró en el POS: no hay nada que revertir");
            }
            case PENDING, IN_FLIGHT, FAILED -> {
                if (sale.get().isRejectedByPos()) {
                    // F6. El POS rechazó la venta: no la tiene, no hay nada que revertir. Esperarla era para siempre.
                    return OutboxResult.skipped("El POS rechazó la venta (" + sale.get().getPosRejectionCode()
                            + "): no hay nada que revertir");
                }
                return OutboxResult.retryable("La venta todavía no está entregada al POS (" + sale.get().getStatus() + ")");
            }
            case SENT -> {
                // Sigue abajo.
            }
        }

        // La reversa vale con la conexión en cualquier estado del vínculo (§9), pero sin llaves no se puede firmar.
        Optional<PosConnection> connection = connectionRepository.findByCompanyId(companyId)
                .filter(PosConnection::isActive)
                .filter(c -> Objects.equals(c.getStore().getId(), message.getStore().getId()));
        if (connection.isEmpty()) {
            return OutboxResult.retryable("La tienda no tiene una conexión activa con esa empresa");
        }

        String reversalKey = OrderReversalService.reversalKey(saleKey, seq);
        PosDelivery delivery = posClient.reverseSale(connection.get(), saleKey, reversalKey, message.getPayload());
        if (delivery == null) {
            return OutboxResult.retryable("Sin respuesta a la reversa");
        }
        return switch (delivery.outcome()) {
            case SENT -> {
                log.info("Reversa registrada en el POS order_id={} company_id={} reversal_key={}",
                        message.getOrder().getId(), companyId, reversalKey);
                yield OutboxResult.delivered(delivery.response());
            }
            case NOT_SENT -> OutboxResult.retryable(delivery.detail(), delivery.retryAfter());
            // Idempotente por clave: reenviar no duplica.
            case UNCERTAIN -> OutboxResult.retryable(delivery.detail() + " — se reenvía con la misma clave");
            case REJECTED -> OutboxResult.permanent(delivery.detail());
        };
    }

    /** Una huérfana en vuelo: la v2 deduplica por clave, así que se reenvía. */
    @Override
    public OutboxResult resolveUncertain(OutboxMessage message, String detail) {
        return OutboxResult.retryable(detail + " — la reversa es idempotente; se reenvía");
    }
}
