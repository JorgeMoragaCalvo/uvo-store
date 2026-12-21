package org.uvo.uvostore.service.order.event;

import io.sentry.Sentry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import org.uvo.uvostore.config.ReleasingJpaTransactionManager;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.service.order.OrderInventoryService;

import java.util.NoSuchElementException;

// Ports ReduceStockOnPayment — runs AFTER_COMMIT on the transaction that confirmed payment
// (OrderStatusServiceImpl.markPaid), same trigger point as Laravel's queued listener on
// PaymentConfirmed.
//
// The decrement itself lives in OrderInventoryService, shared with the cancellation paths that
// restore stock. C5: it uses conditional UPDATEs instead of the read-check-write this class used
// to do, and a line that can't be decremented now leaves a note on the order and reaches Sentry
// instead of only a log line nobody reads.
@Component
public class StockDecrementListener {

    private static final Logger log = LoggerFactory.getLogger(StockDecrementListener.class);

    private final OrderRepository orderRepository;
    private final OrderInventoryService orderInventoryService;
    private final TransactionTemplate newTransaction;

    public StockDecrementListener(OrderRepository orderRepository, OrderInventoryService orderInventoryService,
                                  PlatformTransactionManager transactionManager) {
        this.orderRepository = orderRepository;
        this.orderInventoryService = orderInventoryService;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * R1. <b>Este se queda en el hilo de la petición, y es deliberado.</b> Los otros efectos del pago
     * salieron de él porque van a la red a hablar con un tercero —primero a un executor (R1), ahora al
     * outbox (PROD-13b)—; esto solo toca la base y es rápido. Moverlo abriría una ventana entre "pago
     * confirmado" y "stock descontado" en la que dos compras del último artículo se cruzan y las dos
     * quedan vendidas. Lo que se sacó del hilo es la red, no la corrección — si alguien le pone
     * {@code @Async} aquí, {@code AsyncListenerDispatchTest} falla. Y si el proceso muere antes de que
     * corra, lo recoge {@code StockRecoveryJob} (PROD-13a).
     *
     * <p>F6. Sigue en el mismo hilo, pero ya no dentro del callback {@code AFTER_COMMIT}: ahí la transacción del pago
     * todavía retiene su conexión, y la transacción nueva del descuento pedía una segunda. Con tantos pagos a la vez
     * como conexiones tiene el pool, todos esperaban una que nadie soltaba (la prueba de carga lo vio con 16 pagos y
     * un pool de 10). {@link ReleasingJpaTransactionManager} corre el descuento en cuanto el hilo devuelve la conexión
     * del pago, antes de volver al llamador.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPaymentConfirmed(PaymentConfirmedEvent event) {
        if (!ReleasingJpaTransactionManager.runAfterConnectionRelease(() -> decrement(event))) {
            decrement(event);
        }
    }

    private void decrement(PaymentConfirmedEvent event) {
        try {
            newTransaction.executeWithoutResult(status -> apply(event));
        } catch (Exception e) {
            // G2. Relanzar desde un listener AFTER_COMMIT no consigue nada —la transacción ya se
            // confirmó y el cliente ya pagó—, así que lo único útil es que se sepa. Antes esto salía
            // por el log del framework y no llegaba a Sentry: una venta cobrada cuyo stock no se
            // descontó no dejaba ninguna alerta.
            log.error("Error descontando stock tras el pago order_id={} error={}", event.orderId(), e.getMessage(), e);
            Sentry.captureException(e);
        }
    }

    private void apply(PaymentConfirmedEvent event) {
        Order order = orderRepository.findById(event.orderId())
                .orElseThrow(() -> new NoSuchElementException("Order " + event.orderId() + " not found"));

        log.info("Iniciando descuento de stock por pago confirmado order_id={} order_number={}", order.getId(), order.getOrderNumber());
        orderInventoryService.applyOrderStock(order);
        log.info("Descuento de stock completado order_id={}", order.getId());
    }
}
