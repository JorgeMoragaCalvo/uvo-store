package org.uvo.uvostore.service.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.config.LogContext;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.OrderItem;
import org.uvo.uvostore.entity.order.OrderRefund;
import org.uvo.uvostore.entity.order.OrderReversal;
import org.uvo.uvostore.entity.order.OrderReversalLine;
import org.uvo.uvostore.entity.order.enums.ReversalReason;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxStatus;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.repository.OrderReversalRepository;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductVariationRepository;
import org.uvo.uvostore.repository.UserRepository;
import org.uvo.uvostore.security.AuthPrincipal;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.Money;
import org.uvo.uvostore.service.pos.PosOrderNotifier;
import org.uvo.uvostore.service.pos.PosOrderPayloadMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * S7, contrato v2 §9. Qué parte de una venta se deshizo, por línea, y la reversa que se le manda al POS.
 *
 * <p>Una reversa nace de tres caminos: un reembolso que devuelve productos o envío (el panel elige las líneas), un
 * reembolso total (todo lo que quede) y la cancelación de una orden cobrada (todo lo que quede). Las tres pasan por
 * {@link #record}, en la transacción del reembolso o de la cancelación.
 *
 * <p><b>Montos.</b> Lo que se le devuelve al comprador, IVA incluido: el bruto de la línea es
 * {@code subtotal - descuento (+ IVA si los precios no lo incluyen)}, lo mismo que suma el POS al registrar la venta.
 * Una parte de las unidades se lleva su proporción redondeada; la última, lo que quede, para que las partes sumen el
 * bruto exacto.
 *
 * <p><b>Stock.</b> Con {@code restock} las unidades vuelven a la bodega de la tienda aquí mismo, y quedan en
 * {@code order_items.returned_quantity} con o sin {@code restock}: la restauración de una cancelación o un reembolso
 * total devuelve solo las que no pasaron por una reversa.
 *
 * <p><b>POS.</b> Si la orden tiene una venta en el POS (una fila {@code POS_ORDER} que no se omitió), se encola una
 * fila {@code POS_REVERSAL} con el cuerpo ya fijado. Va por el mismo canal, detrás de la venta, y no sale hasta que la
 * venta esté entregada ({@code PosReversalOutboxHandler}).
 */
@Service
public class OrderReversalService {

    private static final Logger log = LoggerFactory.getLogger(OrderReversalService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final OrderReversalRepository reversalRepository;
    private final OutboxMessageRepository outboxRepository;
    private final ProductRepository productRepository;
    private final ProductVariationRepository variationRepository;
    private final UserRepository userRepository;
    private final PosOrderNotifier posNotifier;

    public OrderReversalService(OrderReversalRepository reversalRepository, OutboxMessageRepository outboxRepository,
                                ProductRepository productRepository, ProductVariationRepository variationRepository,
                                UserRepository userRepository, PosOrderNotifier posNotifier) {
        this.reversalRepository = reversalRepository;
        this.outboxRepository = outboxRepository;
        this.productRepository = productRepository;
        this.variationRepository = variationRepository;
        this.userRepository = userRepository;
        this.posNotifier = posNotifier;
    }

    /** Una línea de la reversa: cuántas unidades de qué línea de la orden, y cuánto dinero. */
    public record PlannedLine(OrderItem item, int quantity, BigDecimal amount) {
    }

    /** Lo que se devuelve: líneas y envío. {@code total} es su suma. */
    public record ReturnPlan(List<PlannedLine> lines, BigDecimal shippingAmount) {
        public BigDecimal total() {
            return lines.stream().map(PlannedLine::amount).reduce(shippingAmount, BigDecimal::add);
        }

        public boolean isEmpty() {
            return lines.isEmpty() && shippingAmount.signum() == 0;
        }
    }

    /** Lo que queda por devolver de una línea. */
    public record Remaining(int quantity, BigDecimal amount) {
    }

    /** Lo que queda por devolver de cada línea de la orden, por id de línea. */
    @Transactional(readOnly = true)
    public Map<Long, Remaining> remainingByItem(Order order) {
        Map<Long, Remaining> reversed = new HashMap<>();
        for (Object[] row : reversalRepository.reversedByItem(order.getId())) {
            reversed.put((Long) row[0], new Remaining(((Number) row[1]).intValue(), (BigDecimal) row[2]));
        }
        Map<Long, Remaining> remaining = new LinkedHashMap<>();
        for (OrderItem item : order.getItems()) {
            Remaining done = reversed.getOrDefault(item.getId(), new Remaining(0, BigDecimal.ZERO));
            remaining.put(item.getId(), new Remaining(item.getQuantity() - done.quantity(),
                    Money.round(gross(order, item).subtract(done.amount()).max(BigDecimal.ZERO))));
        }
        return remaining;
    }

    @Transactional(readOnly = true)
    public BigDecimal remainingShipping(Order order) {
        BigDecimal shipping = order.getShippingCost() == null ? BigDecimal.ZERO : order.getShippingCost();
        return Money.round(shipping.subtract(reversalRepository.shippingReversed(order.getId())).max(BigDecimal.ZERO));
    }

    /**
     * Las líneas que pidió el panel, con su monto. Una línea que no es de la orden, que no tiene unidades o que pide
     * más de las que quedan es un {@link BusinessException}; dos peticiones de la misma línea se suman.
     */
    @Transactional(readOnly = true)
    public ReturnPlan plan(Order order, Collection<OrderRefund.ReturnLine> requested, boolean shipping) {
        Map<Long, Remaining> remaining = remainingByItem(order);
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        for (OrderRefund.ReturnLine line : requested == null ? List.<OrderRefund.ReturnLine>of() : requested) {
            if (line.orderItemId() == null || !remaining.containsKey(line.orderItemId())) {
                throw new BusinessException("La línea " + line.orderItemId() + " no es de esta orden");
            }
            if (line.quantity() <= 0) {
                throw new BusinessException("Cada línea devuelve al menos una unidad");
            }
            quantities.merge(line.orderItemId(), line.quantity(), Integer::sum);
        }
        List<PlannedLine> lines = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : quantities.entrySet()) {
            OrderItem item = itemById(order, entry.getKey());
            Remaining left = remaining.get(entry.getKey());
            int quantity = entry.getValue();
            if (quantity > left.quantity()) {
                throw new BusinessException("De «" + item.getProductName() + "» quedan " + left.quantity()
                        + " unidades por devolver");
            }
            lines.add(new PlannedLine(item, quantity, share(left, quantity)));
        }
        BigDecimal shippingAmount = shipping ? remainingShipping(order) : BigDecimal.ZERO;
        if (shipping && shippingAmount.signum() == 0) {
            throw new BusinessException("El envío de esta orden ya se devolvió o no tenía costo");
        }
        if (lines.isEmpty() && shippingAmount.signum() == 0) {
            throw new BusinessException("Elige al menos un producto o el envío");
        }
        return new ReturnPlan(lines, shippingAmount);
    }

    /** La orden tiene una venta en el POS que se registró o se va a registrar (no omitida). */
    @Transactional(readOnly = true)
    public boolean hasPosSale(Order order) {
        return outboxRepository.findByOrderIdAndType(order.getId(), OutboxType.POS_ORDER).stream()
                .anyMatch(m -> m.getCompanyId() != null && m.getStatus() != OutboxStatus.SKIPPED && !m.isRejectedByPos());
    }

    /**
     * La cancelación de una orden cobrada deshace la venta: todo lo que quede vuelve a bodega y, si se vendió al POS,
     * se le manda la reversa. Una orden sin cobrar no vendió nada. Lo llaman las dos vías del panel que cancelan.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelPaidOrder(Order order) {
        if (order.getPaymentStatus() != org.uvo.uvostore.entity.order.enums.PaymentStatus.PAID) {
            return;
        }
        record(order, remaining(order), ReversalReason.CANCELACION, true, null);
    }

    /** Todo lo que queda: el reembolso total y la cancelación de una orden cobrada. */
    @Transactional(readOnly = true)
    public ReturnPlan remaining(Order order) {
        List<PlannedLine> lines = new ArrayList<>();
        for (Map.Entry<Long, Remaining> entry : remainingByItem(order).entrySet()) {
            Remaining left = entry.getValue();
            if (left.quantity() > 0) {
                lines.add(new PlannedLine(itemById(order, entry.getKey()), left.quantity(), left.amount()));
            }
        }
        return new ReturnPlan(lines, remainingShipping(order));
    }

    /**
     * Registra la reversa, mueve el stock de sus líneas y, si la orden tiene una venta en el POS, encola la reversa.
     * Nada si el plan está vacío (todo se había devuelto ya).
     *
     * <p>Las escrituras de stock limpian el contexto de persistencia ({@code clearAutomatically}): todo lo demás se
     * escribe antes, y el llamador que siga usando la orden tiene que volver a guardarla o leerla.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<OrderReversal> record(Order order, ReturnPlan plan, ReversalReason reason, boolean restock,
                                          OrderRefund refund) {
        if (plan.isEmpty()) {
            return Optional.empty();
        }
        int seq = reversalRepository.maxSeq(order.getId()) + 1;
        OrderReversal reversal = OrderReversal.builder()
                .order(order)
                .seq(seq)
                .refund(refund)
                .reason(reason)
                .restock(restock)
                .shippingAmount(plan.shippingAmount())
                .total(plan.total())
                .actorEmail(actorEmail())
                .build();
        for (PlannedLine line : plan.lines()) {
            reversal.getLines().add(OrderReversalLine.builder()
                    .reversal(reversal)
                    .orderItem(line.item())
                    .quantity(line.quantity())
                    .amount(line.amount())
                    .build());
            line.item().setReturnedQuantity(line.item().getReturnedQuantity() + line.quantity());
        }
        reversalRepository.save(reversal);
        enqueueForPos(order, reversal);
        log.info("Reversa registrada order_id={} seq={} motivo={} restock={} lineas={} total={}",
                order.getId(), seq, reason, restock, plan.lines().size(), plan.total());

        // Al final: cada restoreStock vacía el contexto de persistencia, así que se lee todo antes.
        if (restock && order.isStockApplied() && !order.isStockRestored()) {
            List<long[]> toRestore = new ArrayList<>();
            for (PlannedLine line : plan.lines()) {
                // GAP-03: una línea que no se descontó (sin stock, o sin manageStock) no tiene nada que devolver.
                if (line.item().isStockApplied()) {
                    OrderItem item = line.item();
                    toRestore.add(new long[]{item.getProduct().getId(),
                            item.getVariation() == null ? 0L : item.getVariation().getId(), line.quantity()});
                }
            }
            for (long[] row : toRestore) {
                restore(row[0], row[1] == 0L ? null : row[1], (int) row[2]);
            }
        }
        return Optional.of(reversal);
    }

    private void restore(Long productId, Long variationId, int quantity) {
        if (variationId != null) {
            // POS-5: el padre antes que la variación, como en OrderInventoryService.
            productRepository.findByIdForUpdate(productId);
            variationRepository.restoreStock(variationId, quantity);
            productRepository.recalculateStockFromVariations(productId);
        } else {
            productRepository.restoreStock(productId, quantity);
        }
    }

    private void enqueueForPos(Order order, OrderReversal reversal) {
        for (OutboxMessage sale : outboxRepository.findByOrderIdAndType(order.getId(), OutboxType.POS_ORDER)) {
            if (sale.getCompanyId() == null || sale.getStatus() == OutboxStatus.SKIPPED || sale.isRejectedByPos()) {
                // Una venta que no se va a registrar, o que el POS rechazó (F6), no tiene nada que revertir.
                continue;
            }
            Long companyId = sale.getCompanyId();
            String saleKey = PosOrderPayloadMapper.idempotencyKey(order.getOrderNumber(), companyId);
            String reversalKey = reversalKey(saleKey, reversal.getSeq());
            Map<String, Object> body = body(order, reversal, companyId, reversalKey);
            if (((Number) body.get("total")).longValue() <= 0) {
                // Líneas sin productos de esta empresa, o de monto cero (un cupón del 100 %): el POS no admite una
                // reversa sin dinero.
                log.info("Reversa sin monto para la empresa, no se envía order_id={} company_id={} seq={}",
                        order.getId(), companyId, reversal.getSeq());
                continue;
            }
            Instant now = Instant.now();
            outboxRepository.save(OutboxMessage.builder()
                    .order(order)
                    .store(order.getStore())
                    .type(OutboxType.POS_REVERSAL)
                    .companyId(companyId)
                    .dedupKey(reversalDedupKey(order.getId(), companyId, reversal.getSeq()))
                    .payload(JSON.writeValueAsString(body))
                    .status(OutboxStatus.PENDING)
                    .attempts(0)
                    .nextAttemptAt(now)
                    .createdAt(now)
                    .updatedAt(now)
                    .requestId(LogContext.requestId())
                    .build());
        }
    }

    /**
     * El cuerpo de la reversa (contrato v2 §9). Las líneas son las que se le vendieron a esta empresa, juntas por
     * Producto del POS; el total es su suma más el envío.
     */
    Map<String, Object> body(Order order, OrderReversal reversal, Long companyId, String reversalKey) {
        Map<Long, long[]> byProduct = new LinkedHashMap<>();
        for (OrderReversalLine line : reversal.getLines()) {
            Optional<Long> productId = posNotifier.posProductId(line.getOrderItem(), companyId);
            if (productId.isEmpty()) {
                continue;
            }
            long[] sums = byProduct.computeIfAbsent(productId.get(), id -> new long[2]);
            sums[0] += line.getQuantity();
            sums[1] += amount(line.getAmount());
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        long total = amount(reversal.getShippingAmount());
        for (Map.Entry<Long, long[]> entry : byProduct.entrySet()) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("product_id", entry.getKey());
            line.put("quantity", entry.getValue()[0]);
            line.put("amount", entry.getValue()[1]);
            lines.add(line);
            total += entry.getValue()[1];
        }
        Map<String, Object> actor = new LinkedHashMap<>();
        actor.put("store", order.getStore().getSlug());
        if (reversal.getActorEmail() != null) {
            actor.put("email", reversal.getActorEmail());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reversal_key", reversalKey);
        body.put("reason", reversal.getReason().name());
        body.put("restock", reversal.isRestock());
        body.put("lines", lines);
        body.put("shipping_amount", amount(reversal.getShippingAmount()));
        body.put("total", total);
        body.put("actor", actor);
        return body;
    }

    public static String reversalKey(String saleKey, int seq) {
        return saleKey + ":R" + seq;
    }

    public static String reversalDedupKey(Long orderId, Long companyId, int seq) {
        return "posrev:" + orderId + ":" + companyId + ":R" + seq;
    }

    /** El n de la clave de una fila {@code POS_REVERSAL}, leído de su clave de deduplicación; nulo si no la tiene. */
    public static Integer reversalSeq(String dedupKey) {
        if (dedupKey == null || !dedupKey.startsWith("posrev:")) {
            return null;
        }
        int at = dedupKey.lastIndexOf(":R");
        try {
            return at < 0 ? null : Integer.valueOf(dedupKey.substring(at + 2));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** El bruto de la línea: lo que pagó el comprador por ella, IVA incluido, como lo suma el POS. */
    static BigDecimal gross(Order order, OrderItem item) {
        BigDecimal value = item.getSubtotal().subtract(item.getDiscountAmount());
        if (!order.isTaxIncluded() && item.getTaxAmount() != null) {
            value = value.add(item.getTaxAmount());
        }
        return Money.round(value);
    }

    /** La parte de {@code quantity} unidades de lo que queda: proporcional y redondeada, o todo si son las últimas. */
    static BigDecimal share(Remaining left, int quantity) {
        if (quantity >= left.quantity()) {
            return left.amount();
        }
        BigDecimal part = left.amount().multiply(BigDecimal.valueOf(quantity))
                .divide(BigDecimal.valueOf(left.quantity()), 0, RoundingMode.HALF_UP);
        return Money.round(part.min(left.amount()));
    }

    private static OrderItem itemById(Order order, Long id) {
        return order.getItems().stream().filter(i -> i.getId().equals(id)).findFirst()
                .orElseThrow(() -> new BusinessException("La línea " + id + " no es de esta orden"));
    }

    private static long amount(BigDecimal value) {
        return value == null ? 0L : value.setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    private String actorEmail() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthPrincipal principal)
                || principal.id() == null || !"ADMIN".equals(principal.type())) {
            return null;
        }
        return userRepository.findById(principal.id()).map(u -> u.getEmail()).orElse(null);
    }
}
