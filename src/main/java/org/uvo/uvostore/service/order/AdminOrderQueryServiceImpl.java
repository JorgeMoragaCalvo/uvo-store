package org.uvo.uvostore.service.order;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.common.Address;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.OrderItem;
import org.uvo.uvostore.entity.order.enums.OrderStatus;
import org.uvo.uvostore.entity.order.enums.PaymentStatus;
import org.uvo.uvostore.repository.OrderRefundRepository;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.security.TenantContext;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

@Service
public class AdminOrderQueryServiceImpl implements AdminOrderQueryService {

    private final OrderRepository orderRepository;
    private final OrderRefundRepository refundRepository;
    private final OutboxMessageRepository outboxRepository;

    public AdminOrderQueryServiceImpl(OrderRepository orderRepository, OrderRefundRepository refundRepository,
                                      OutboxMessageRepository outboxRepository) {
        this.orderRepository = orderRepository;
        this.refundRepository = refundRepository;
        this.outboxRepository = outboxRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<AdminOrderSummaryDto> search(AdminOrderSearchCriteria criteria, Pageable pageable) {
        return orderRepository.findAll(buildSpecification(criteria), pageable).map(this::toSummaryDto);
    }

    @Override
    @Transactional(readOnly = true)
    public AdminOrderStatsDto getStats() {
        Long storeId = TenantContext.requireStoreId();
        return new AdminOrderStatsDto(
                orderRepository.count((root, query, cb) -> cb.equal(root.get("store").get("id"), storeId)),
                orderRepository.count((root, query, cb) -> cb.and(
                        cb.equal(root.get("store").get("id"), storeId), cb.equal(root.get("status"), OrderStatus.PENDING))),
                orderRepository.count((root, query, cb) -> cb.and(
                        cb.equal(root.get("store").get("id"), storeId), cb.equal(root.get("paymentStatus"), PaymentStatus.PAID))),
                orderRepository.count((root, query, cb) -> cb.and(
                        cb.equal(root.get("store").get("id"), storeId), cb.equal(root.get("status"), OrderStatus.PROCESSING))),
                orderRepository.count((root, query, cb) -> cb.and(
                        cb.equal(root.get("store").get("id"), storeId), cb.equal(root.get("status"), OrderStatus.SHIPPED))),
                orderRepository.count((root, query, cb) -> cb.and(
                        cb.equal(root.get("store").get("id"), storeId), cb.equal(root.get("status"), OrderStatus.CANCELLED))),
                orderRepository.count(stockShortage().and((root, query, cb) -> cb.equal(root.get("store").get("id"), storeId))),
                outboxRepository.countFailedForStore(storeId)
        );
    }

    /**
     * GAP-03. Las que esperan una salida: marcadas y todavía cobradas. Un reembolso total o una cancelación las saca
     * de aquí aunque la marca siga puesta, porque ya no hay nada que despachar.
     */
    private static Specification<Order> stockShortage() {
        return (root, query, cb) -> cb.and(
                cb.isTrue(root.get("stockShortage")),
                cb.equal(root.get("paymentStatus"), PaymentStatus.PAID),
                cb.notEqual(root.get("status"), OrderStatus.CANCELLED));
    }

    @Override
    @Transactional(readOnly = true)
    public AdminOrderDetailDto getById(Long id) {
        Order order = orderRepository.findById(id)
                .filter(o -> o.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Order " + id + " not found"));
        return toDetailDto(order);
    }

    private Specification<Order> buildSpecification(AdminOrderSearchCriteria criteria) {
        List<Specification<Order>> specs = new ArrayList<>();
        Long storeId = TenantContext.requireStoreId();
        specs.add((root, query, cb) -> cb.equal(root.get("store").get("id"), storeId));

        if (criteria.search() != null && !criteria.search().isBlank()) {
            String term = "%" + criteria.search().toLowerCase() + "%";
            specs.add((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("orderNumber")), term),
                    cb.like(cb.lower(root.get("customerEmail")), term),
                    cb.like(cb.lower(root.get("customerFirstName")), term),
                    cb.like(cb.lower(root.get("customerLastName")), term)
            ));
        }

        if (criteria.tab() != null) {
            switch (criteria.tab()) {
                case "pending" -> specs.add((root, query, cb) -> cb.equal(root.get("status"), OrderStatus.PENDING));
                case "paid" -> specs.add((root, query, cb) -> cb.equal(root.get("paymentStatus"), PaymentStatus.PAID));
                case "processing" -> specs.add((root, query, cb) -> cb.equal(root.get("status"), OrderStatus.PROCESSING));
                case "shipped" -> specs.add((root, query, cb) -> cb.equal(root.get("status"), OrderStatus.SHIPPED));
                case "cancelled" -> specs.add((root, query, cb) -> cb.equal(root.get("status"), OrderStatus.CANCELLED));
                case "stock" -> specs.add(stockShortage());
                default -> { /* "all" — no filter */ }
            }
        }

        if (criteria.paymentStatus() != null && !criteria.paymentStatus().isBlank()) {
            PaymentStatus status = PaymentStatus.valueOf(criteria.paymentStatus().toUpperCase());
            specs.add((root, query, cb) -> cb.equal(root.get("paymentStatus"), status));
        }

        if (criteria.deliveryDate() != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("deliveryDate"), criteria.deliveryDate()));
        }

        return specs.stream().reduce(Specification::and).orElse(null);
    }

    private AdminOrderSummaryDto toSummaryDto(Order order) {
        return new AdminOrderSummaryDto(
                order.getId(), order.getOrderNumber(), order.getCustomerEmail(), order.getCustomerFirstName(),
                order.getCustomerLastName(), order.getStatus().name(), order.getPaymentStatus().name(),
                order.getFulfillmentStatus().name(), order.getTotal(), order.getItems().size(), order.getCreatedAt(),
                order.isStockShortage(), order.getDeliveryDate()
        );
    }

    private AdminOrderDetailDto toDetailDto(Order order) {
        List<AdminOrderItemDto> items = order.getItems().stream()
                .map(item -> toItemDto(item, order.isStockShortage()))
                .toList();
        List<OrderRefundDto> refunds = refundRepository.findByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                .map(this::toRefundDto)
                .toList();

        return new AdminOrderDetailDto(
                order.getId(), order.getOrderNumber(),
                order.getCustomer() != null ? order.getCustomer().getId() : null,
                order.getCustomerEmail(), order.getCustomerFirstName(), order.getCustomerLastName(), order.getCustomerPhone(),
                order.getStatus().name(), order.getPaymentStatus().name(), order.getFulfillmentStatus().name(),
                order.getSubtotal(), order.getDiscountAmount(), order.getShippingCost(), order.getTaxAmount(), order.getTotal(),
                order.getPaymentMethod() == null ? null : order.getPaymentMethod().name(), order.getTrackingNumber(), order.getTrackingUrl(),
                toAddressDto(order.getShippingAddress()), toAddressDto(order.getBillingAddress()),
                order.getShippingRegion(), order.getShippingCommune(), order.getShippingPostalCode(),
                order.getCustomerNotes(), order.getNotes(), items,
                order.getCreatedAt(), order.getShippedAt(), order.getDeliveredAt(),
                refundRepository.totalRefunded(order.getId()), refunds, order.isStockShortage(),
                order.isTaxIncluded(), order.getShippingMethod(), order.isPickup(), order.getDeliveryDate()
        );
    }

    private OrderRefundDto toRefundDto(org.uvo.uvostore.entity.order.OrderRefund refund) {
        return new OrderRefundDto(
                refund.getId(), refund.getAmount(), refund.getType().name(), refund.getStatus().name(),
                refund.getGatewayReference(), refund.getReason(),
                // Nulo si lo hizo un usuario que ya no existe: el reembolso sobrevive a la baja de
                // quien lo pidió (ON DELETE SET NULL).
                refund.getUser() == null ? null : refund.getUser().getName(),
                refund.getCreatedAt()
        );
    }

    private AdminOrderItemDto toItemDto(OrderItem item, boolean orderShortage) {
        // GAP-03. Una línea sin marca de stock no siempre es una que falta: un producto sin manageStock nunca se
        // descuenta. Y si la orden ya no está bloqueada (se liberó), ninguna falta para el panel.
        boolean missing = orderShortage && !item.isStockApplied()
                && (item.getVariation() != null || item.getProduct().isManageStock());
        return new AdminOrderItemDto(
                item.getId(), item.getProduct().getId(), item.getProductName(), item.getProductSku(),
                item.getVariation() != null ? item.getVariation().getId() : null,
                item.getQuantity(), item.getPrice(), item.getSubtotal(), missing
        );
    }

    private AddressDto toAddressDto(Address address) {
        if (address == null) {
            return null;
        }
        return new AddressDto(
                address.getFirstName(), address.getLastName(), address.getCompany(), address.getAddressLine1(),
                address.getAddressLine2(), address.getCity(), address.getState(), address.getPostalCode(),
                address.getCountry(), address.getPhone()
        );
    }
}
