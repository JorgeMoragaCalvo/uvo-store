package org.uvo.uvostore.service.payment;

import io.sentry.Sentry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.OrderRefund;
import org.uvo.uvostore.entity.order.OrderStatusHistory;
import org.uvo.uvostore.entity.order.enums.PaymentMethodType;
import org.uvo.uvostore.entity.order.enums.PaymentStatus;
import org.uvo.uvostore.entity.order.enums.RefundStatus;
import org.uvo.uvostore.entity.order.enums.RefundType;
import org.uvo.uvostore.entity.order.enums.ReversalReason;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.repository.OrderRefundRepository;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.OrderStatusHistoryRepository;
import org.uvo.uvostore.repository.UserRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.Money;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;
import org.uvo.uvostore.service.order.OrderReversalService;
import org.uvo.uvostore.service.order.OrderStatusService;
import org.uvo.uvostore.service.order.PaymentService;

import java.math.BigDecimal;
import java.util.NoSuchElementException;

/**
 * G4. Devolver dinero. Hasta aquí {@code PaymentStatus.REFUNDED} existía en el enum y no había nada
 * detrás: el panel marcaba una orden como devuelta, restauraba el inventario y no llamaba a ninguna
 * pasarela. Se podía vender y no se podía devolver, y dos clics dejaban la base diciendo "devuelto"
 * mientras la pasarela seguía diciendo "cobrado".
 *
 * <p>Este servicio es el despachador —el equivalente de {@code PaymentReconciliationService} para el
 * camino contrario—: valida cuánto se puede devolver, le pide a la pasarela de la orden que lo haga,
 * y solo entonces escribe. <b>El orden importa</b>: si la pasarela rechaza, lanza, la transacción se
 * deshace y la intención queda FAILED. Si no se sabe qué hizo la pasarela (GAP-01), la intención queda
 * PENDING y su importe sigue reservado.
 *
 * <p>No hace falta {@code TenantContext.runWithin} como en la conciliación: esto siempre sale de una
 * petición del panel, así que {@code TenantResolutionFilter} ya puso el tenant.
 */
@Service
public class RefundService {

    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    private final OrderRepository orderRepository;
    private final OrderRefundRepository refundRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final UserRepository userRepository;
    private final OrderStatusService orderStatusService;
    private final PaymentService paymentService;
    private final WebpayService webpayService;
    private final MercadoPagoService mercadoPagoService;
    private final RefundIntentStore intentStore;
    private final AuditTrail auditTrail;
    private final OrderReversalService reversals;

    public RefundService(OrderRepository orderRepository, OrderRefundRepository refundRepository,
                         OrderStatusHistoryRepository historyRepository, UserRepository userRepository,
                         OrderStatusService orderStatusService, PaymentService paymentService,
                         WebpayService webpayService, MercadoPagoService mercadoPagoService,
                         RefundIntentStore intentStore, AuditTrail auditTrail, OrderReversalService reversals) {
        this.orderRepository = orderRepository;
        this.refundRepository = refundRepository;
        this.historyRepository = historyRepository;
        this.userRepository = userRepository;
        this.orderStatusService = orderStatusService;
        this.paymentService = paymentService;
        this.webpayService = webpayService;
        this.mercadoPagoService = mercadoPagoService;
        this.intentStore = intentStore;
        this.auditTrail = auditTrail;
        this.reversals = reversals;
    }

    /**
     * Devuelve dinero a través de la pasarela con que se cobró la orden.
     */
    @Transactional
    public OrderRefund refund(RefundCommand command) {
        Order order = lockedOrder(command.orderId());
        // GAP-04. Con una intención PENDING, el "ya devuelto" la incluye, así que un segundo reembolso del mismo monto
        // deriva otra clave de idempotencia (RefundIntentStore) y Stripe o MercadoPago no lo reconocen como repetido:
        // si el primero sí salió, el dinero se devolvía dos veces. Primero se resuelve el pendiente.
        if (refundRepository.countByOrderIdAndStatus(order.getId(), RefundStatus.PENDING) > 0) {
            throw new BusinessException("Hay un reembolso pendiente de confirmar en esta orden: revísalo en la pasarela "
                    + "y resuélvelo antes de pedir otro");
        }
        BigDecimal amount = resolveAmount(order, requestedAmount(order, command));
        // Se calcula ANTES de escribir nada: en cuanto se guarde la fila, el saldo cambia.
        boolean closesOrder = closesOrder(order, amount);

        // F12. La intención se guarda y se confirma ANTES de mover un peso, en su propia transacción.
        // El fallo que esto cubre no es que la pasarela rechace —eso lanza, se deshace todo y la
        // intención queda FAILED— sino el contrario: la pasarela devuelve el dinero y
        // luego se cae lo local. Antes eso dejaba el dinero fuera y la base diciendo que no se había
        // devuelto nada, así que el reintento del operador lo devolvía por segunda vez. Este commit es
        // el que sobrevive a esa caída.
        OrderRefund intent = intentStore.open(order, amount, closesOrder ? RefundType.FULL : RefundType.PARTIAL, command);

        String reference;
        try {
            reference = switch (order.getPaymentMethod()) {
                case STRIPE -> paymentService.refund(order.getId(), amount, intent.getIdempotencyKey());
                case WEBPAY -> webpayService.refund(order.getId(), amount);
                case MERCADOPAGO -> mercadoPagoService.refund(order.getId(), amount, intent.getIdempotencyKey());
                // No hay pasarela contra la que pedir nada: una transferencia se devuelve por el banco,
                // y luego se registra aquí con recordExternal.
                case MANUAL -> throw new BusinessException(
                        "Esta orden se pagó fuera de una pasarela: registra el reembolso con el endpoint de reembolso externo");
            };
        } catch (BusinessException e) {
            // La pasarela dijo no: la intención se marca fallida —también en su propia transacción, para
            // que sobreviva al rollback de ésta— y el saldo vuelve a quedar disponible. Sin esto, un
            // rechazo dejaría mordido para siempre un dinero que nunca salió.
            intentStore.fail(intent.getId());
            throw e;
        } catch (RuntimeException e) {
            // GAP-01. Todo lo demás —un timeout, una conexión cortada, un 5xx— no dice si el dinero salió, y
            // tratarlo como un rechazo liberaba el saldo: si la pasarela sí había devuelto, el siguiente
            // reembolso con otro importe se autorizaba sobre dinero que ya no estaba. La intención se queda
            // PENDING y el importe reservado hasta que alguien lo compruebe en la pasarela (GatewayRejection
            // decide qué cuenta como rechazo). Se responde con un BusinessException para que el panel muestre
            // el aviso: con un 500, handleAdminApiError lo cambiaría por un "no se pudo" genérico.
            log.error("Reembolso con resultado incierto, queda PENDING order_id={} refund_id={} monto={} pasarela={} error={}",
                    order.getId(), intent.getId(), amount, order.getPaymentMethod(), e.getMessage());
            Sentry.captureException(e);
            String gateway = gatewayName(order.getPaymentMethod());
            throw new BusinessException("No se pudo confirmar si " + gateway + " hizo el reembolso de " + amount
                    + ". El monto queda reservado: revísalo en el panel de " + gateway
                    + " y marca en esta orden si el reembolso se hizo o no");
        }

        return complete(intent, order, amount, reference, closesOrder, command);
    }

    /**
     * Registra un reembolso que ya se hizo fuera de este sistema —en el panel de Transbank, Stripe o
     * MercadoPago—, sin llamar a nadie. Existe porque la alternativa es peor: si no hay forma de
     * anotarlo, la base se queda diciendo que la orden sigue cobrada y nadie lo corrige nunca.
     */
    @Transactional
    public OrderRefund recordExternal(RefundCommand command) {
        if (command.reason() == null || command.reason().isBlank()) {
            // Es el único dato que explica un movimiento que este sistema no puede verificar.
            throw new BusinessException("Un reembolso externo necesita un motivo");
        }
        Order order = lockedOrder(command.orderId());
        BigDecimal amount = resolveAmount(order, requestedAmount(order, command));
        // El tipo es EXTERNAL lo cubra todo o no —lo que distingue a estos es que el dinero no se
        // movió desde aquí—, así que si cierra la orden se decide aparte, por el saldo.
        return registerExternal(order, amount, closesOrder(order, amount), command);
    }

    /**
     * GAP-02. Cierra una intención {@code PENDING} con lo que el operador comprobó en el panel de la pasarela, sin
     * llamar a nadie. Hasta aquí la única salida era el {@code UPDATE} a mano que describe V21.
     *
     * <p>No es lo mismo que un reembolso externo: ése agrega una fila y descuenta otra vez del saldo, cuando el
     * importe de la intención ya está reservado. Usarlo para corregir una intención pendiente contaría el mismo
     * dinero dos veces.
     */
    @Transactional
    public OrderRefund resolve(ResolveRefundCommand command) {
        if (command.note() == null || command.note().isBlank()) {
            throw new BusinessException("Resolver un reembolso pendiente necesita una nota");
        }
        boolean completed = command.outcome() == RefundResolution.COMPLETED;
        if (completed && (command.reference() == null || command.reference().isBlank())) {
            throw new BusinessException("Indica la referencia del reembolso en la pasarela");
        }
        // Sin el guard de PAID de lockedOrder: una orden ya REFUNDED también puede tener una intención colgando.
        Long storeId = TenantContext.requireStoreId();
        Order order = orderRepository.findByIdForUpdate(command.orderId())
                .filter(o -> o.getStore().getId().equals(storeId))
                .orElseThrow(() -> new NoSuchElementException("Order " + command.orderId() + " not found"));
        OrderRefund refund = refundRepository.findById(command.refundId())
                .filter(r -> r.getOrder().getId().equals(order.getId()))
                .orElseThrow(() -> new NoSuchElementException("Refund " + command.refundId() + " not found"));
        if (refund.getStatus() != RefundStatus.PENDING) {
            throw new BusinessException("Este reembolso ya está resuelto (" + refund.getStatus() + ")");
        }

        refund.setStatus(command.outcome().status());
        if (completed) {
            refund.setGatewayReference(command.reference().trim());
        }
        refundRepository.save(refund);

        BigDecimal amount = refund.getAmount();
        String detail = completed
                ? "Reembolso pendiente de " + amount + " confirmado como hecho (referencia " + refund.getGatewayReference() + ")"
                : "Reembolso pendiente de " + amount + " confirmado como no hecho: el monto vuelve a estar disponible";
        detail += ". Nota: " + command.note().trim();
        log.info("Reembolso pendiente resuelto order_id={} refund_id={} monto={} resultado={}",
                order.getId(), refund.getId(), amount, command.outcome());
        // La referencia y la nota no van aquí, igual que el motivo en el resto de reembolsos: la nota queda en el
        // historial de la orden.
        auditTrail.record(AuditEntry.of(AuditAction.REFUND_RESOLVE, AuditTargetType.ORDER, order.getId())
                .details(RefundIntentStore.refundDetails(refund, order).with("outcome", command.outcome())));

        // El importe ya contaba en el saldo mientras estaba PENDING, así que confirmarlo no lo cambia: si con él no
        // queda nada por devolver, la compra se deshace como en finish.
        boolean closes = completed && order.getPaymentStatus() == PaymentStatus.PAID && remaining(order).signum() == 0;
        if (completed) {
            detail = reverse(order, refund, closes, detail);
        }
        if (closes) {
            orderStatusService.markRefunded(order.getId(), detail);
        } else {
            appendHistory(order, detail);
        }
        return refund;
    }

    private OrderRefund complete(OrderRefund intent, Order order, BigDecimal amount, String reference,
                                 boolean closesOrder, RefundCommand command) {
        intent.setGatewayReference(reference);
        intent.setStatus(RefundStatus.COMPLETED);
        return finish(refundRepository.save(intent), order, amount, reference, closesOrder, command);
    }

    /**
     * F12. El reembolso externo no pasa por ninguna pasarela —el dinero ya se movió en el panel del
     * proveedor—, así que no hay intención que abrir: nace {@code COMPLETED} y sin clave, porque no hay
     * ninguna llamada remota que deduplicar.
     */
    private OrderRefund registerExternal(Order order, BigDecimal amount, boolean closesOrder, RefundCommand command) {
        User user = command.userId() == null ? null : userRepository.findById(command.userId()).orElse(null);
        OrderRefund refund = refundRepository.save(OrderRefund.builder()
                .order(order)
                .amount(amount)
                .type(RefundType.EXTERNAL)
                .reason(command.reason())
                .user(user)
                .status(RefundStatus.COMPLETED)
                // S7: lo que se devuelve, como en la intención de un reembolso por pasarela.
                .returnLines(command.lines() == null || command.lines().isEmpty() ? null
                        : java.util.List.copyOf(command.lines()))
                .returnShipping(command.returnShipping())
                .restock(command.restock())
                .build());
        return finish(refund, order, amount, null, closesOrder, command);
    }

    private OrderRefund finish(OrderRefund refund, Order order, BigDecimal amount, String reference,
                               boolean closesOrder, RefundCommand command) {
        RefundType type = refund.getType();
        String detail = describe(type, amount, reference, command.reason());
        log.info("Reembolso registrado order_id={} order_number={} monto={} tipo={} referencia={}",
                order.getId(), order.getOrderNumber(), amount, type, reference);
        // PROD-18. En la transacción del reembolso: si lo local se cae después de la pasarela, esta fila se
        // deshace con él, y queda la de la intención (REFUND_REQUEST, ya confirmada) para reconciliar.
        auditTrail.record(AuditEntry.of(type == RefundType.EXTERNAL ? AuditAction.REFUND_RECORD_EXTERNAL
                        : AuditAction.REFUND_ISSUE, AuditTargetType.ORDER, order.getId())
                .details(RefundIntentStore.refundDetails(refund, order).with("closesOrder", closesOrder)));

        detail = reverse(order, refund, closesOrder, detail);
        if (closesOrder) {
            // Se devolvió todo el saldo: la compra queda deshecha. markRefunded es idempotente y
            // devuelve stock y cupón, igual que una cancelación.
            orderStatusService.markRefunded(order.getId(), detail);
        } else {
            // Una devolución parcial no deshace la compra: la orden sigue PAID, y el stock y el cupón
            // se quedan como están. Solo queda anotada.
            appendHistory(order, detail);
        }
        return refund;
    }

    /**
     * S7. Con productos o envío, el monto es lo que suman (lo calcula el servidor); si el panel mandó un monto, tiene que
     * coincidir. Devolverlos a bodega antes de que el stock de la orden se haya descontado los inventaría, así que se
     * rechaza hasta que se descuente. Sin productos, el monto pedido (nulo = todo el saldo).
     */
    private BigDecimal requestedAmount(Order order, RefundCommand command) {
        if (!command.returnsGoods()) {
            return command.amount();
        }
        OrderReversalService.ReturnPlan plan = reversals.plan(order, command.lines(), command.returnShipping());
        if (command.restock() && !order.isStockApplied() && !order.isStockRestored() && !plan.lines().isEmpty()) {
            throw new BusinessException("El stock de esta orden todavía no se descontó: espera unos minutos para "
                    + "devolver productos a bodega, o reembólsalos sin devolverlos");
        }
        BigDecimal total = Money.round(plan.total());
        if (command.amount() != null && Money.round(command.amount()).compareTo(total) != 0) {
            throw new BusinessException("El monto (" + Money.round(command.amount()) + ") no coincide con lo que "
                    + "suman los productos y el envío elegidos (" + total + ")");
        }
        return total;
    }

    /**
     * S7. La reversa de un reembolso confirmado: las líneas que pidió el panel o, si el reembolso cierra la orden, todo
     * lo que quede (con la mercadería de vuelta salvo que el panel dijera que no). Un reembolso solo por monto que no
     * cierra la orden no devuelve productos: si la orden se vendió al POS, queda anotado que no se le informa.
     * Devuelve el detalle para el historial, con esa nota si corresponde.
     */
    private String reverse(Order order, OrderRefund refund, boolean closesOrder, String detail) {
        boolean goods = (refund.getReturnLines() != null && !refund.getReturnLines().isEmpty()) || refund.isReturnShipping();
        if (!goods && !closesOrder) {
            return reversals.hasPosSale(order)
                    ? detail + ". No indica productos: no se informa al POS (el documento no cambia)"
                    : detail;
        }
        try {
            OrderReversalService.ReturnPlan plan = closesOrder
                    ? reversals.remaining(order)
                    : reversals.plan(order, refund.getReturnLines(), refund.isReturnShipping());
            reversals.record(order, plan, ReversalReason.REEMBOLSO, goods ? refund.isRestock() : true, refund);
        } catch (BusinessException e) {
            // Entre la intención y su confirmación la orden pudo cambiar (una cancelación ya devolvió todo): el dinero
            // ya salió, así que el reembolso se confirma igual y solo se anota.
            log.warn("Reembolso confirmado sin reversa order_id={} refund_id={} motivo={}",
                    order.getId(), refund.getId(), e.getMessage());
            return detail + ". No se registró la devolución de productos: " + e.getMessage();
        }
        return detail;
    }

    /**
     * La orden bloqueada hasta el fin de la transacción, y con el saldo listo para validarse. El
     * cerrojo es lo que impide que dos reembolsos simultáneos lean el mismo "ya devuelto" y entre los
     * dos autoricen más dinero del que se cobró.
     */
    private Order lockedOrder(Long orderId) {
        Long storeId = TenantContext.requireStoreId();
        Order order = orderRepository.findByIdForUpdate(orderId)
                .filter(o -> o.getStore().getId().equals(storeId))
                .orElseThrow(() -> new NoSuchElementException("Order " + orderId + " not found"));

        // Una orden ya devuelta del todo queda REFUNDED, así que este guard también cierra el paso a
        // reembolsar dos veces lo mismo. Una con reembolsos parciales sigue PAID y puede recibir más.
        if (order.getPaymentStatus() != PaymentStatus.PAID) {
            throw new BusinessException("Solo se puede reembolsar una orden pagada (esta está "
                    + order.getPaymentStatus() + ")");
        }
        return order;
    }

    private BigDecimal resolveAmount(Order order, BigDecimal requested) {
        BigDecimal remaining = remaining(order);
        if (requested == null) {
            // Null es "todo lo que quede": el caso normal, y así el llamador no tiene que calcular el
            // saldo para un reembolso total.
            return remaining;
        }
        // F06: a pesos enteros, que es lo que la pasarela va a devolver de verdad —las tres redondean
        // así antes de llamar. Guardar 1.000,50 en order_refunds mientras se devuelven 1.001 deja el
        // saldo restante mintiendo por medio peso en cada reembolso parcial.
        BigDecimal amount = Money.round(requested);
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("El monto a reembolsar debe ser mayor que cero");
        }
        if (amount.compareTo(remaining) > 0) {
            throw new BusinessException("No se puede reembolsar " + amount + ": de esta orden quedan "
                    + remaining + " por devolver");
        }
        return amount;
    }

    private BigDecimal remaining(Order order) {
        BigDecimal alreadyRefunded = refundRepository.totalRefunded(order.getId());
        // F06: el saldo, en la misma unidad que todo lo demás. Total y reembolsos ya son enteros, así
        // que esto no mueve ningún importe; lo que evita es que closesOrder compare dos números
        // iguales con escalas distintas.
        return Money.round(order.getTotal().subtract(alreadyRefunded));
    }

    // Cierra la orden si se lleva todo lo que quedaba. Lo decide el saldo y no el llamador, para que
    // no puedan discrepar — y se consulta antes de guardar el reembolso, que cambia ese saldo.
    private boolean closesOrder(Order order, BigDecimal amount) {
        return amount.compareTo(remaining(order)) == 0;
    }

    private String describe(RefundType type, BigDecimal amount, String reference, String reason) {
        String detail = switch (type) {
            case FULL -> "Reembolso total de " + amount;
            case PARTIAL -> "Reembolso parcial de " + amount;
            case EXTERNAL -> "Reembolso de " + amount + " hecho fuera del sistema y registrado a mano";
        };
        if (reference != null) {
            detail += " (referencia " + reference + ")";
        }
        if (reason != null && !reason.isBlank()) {
            detail += ". Motivo: " + reason;
        }
        return detail;
    }

    private static String gatewayName(PaymentMethodType method) {
        return switch (method) {
            case STRIPE -> "Stripe";
            case WEBPAY -> "Webpay";
            case MERCADOPAGO -> "MercadoPago";
            case MANUAL -> "la pasarela";
        };
    }

    private void appendHistory(Order order, String notes) {
        OrderStatusHistory history = new OrderStatusHistory();
        history.setOrder(order);
        history.setStatus(order.getStatus().name());
        history.setNotes(notes);
        historyRepository.save(history);
    }
}
