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
import java.util.Map;
import java.util.NoSuchElementException;
import org.uvo.uvostore.entity.order.OrderPosDocument;
import org.uvo.uvostore.repository.OrderPosDocumentRepository;
import org.uvo.uvostore.repository.OrderPosDocumentPdfRepository;
import org.uvo.uvostore.entity.order.OrderPosDocumentPdf;
import java.util.HashSet;
import java.util.Set;

@Service
public class AdminOrderQueryServiceImpl implements AdminOrderQueryService {

    private final OrderRepository orderRepository;
    private final OrderRefundRepository refundRepository;
    private final OutboxMessageRepository outboxRepository;
    private final OrderPosDocumentRepository posDocumentRepository;
    private final OrderPosDocumentPdfRepository posDocumentPdfRepository;
    private final org.uvo.uvostore.repository.OrderPosCreditNoteRepository creditNoteRepository;
    private final OrderReversalService reversals;
    private final org.uvo.uvostore.service.pos.PosCreditNotePdfStore creditNotePdfStore;

    public AdminOrderQueryServiceImpl(OrderRepository orderRepository, OrderRefundRepository refundRepository,
                                      OutboxMessageRepository outboxRepository,
                                      OrderPosDocumentRepository posDocumentRepository,
                                      OrderPosDocumentPdfRepository posDocumentPdfRepository,
                                      OrderReversalService reversals,
                                      org.uvo.uvostore.repository.OrderPosCreditNoteRepository creditNoteRepository,
                                      org.uvo.uvostore.service.pos.PosCreditNotePdfStore creditNotePdfStore) {
        this.creditNotePdfStore = creditNotePdfStore;
        this.creditNoteRepository = creditNoteRepository;
        this.orderRepository = orderRepository;
        this.refundRepository = refundRepository;
        this.outboxRepository = outboxRepository;
        this.posDocumentRepository = posDocumentRepository;
        this.posDocumentPdfRepository = posDocumentPdfRepository;
        this.reversals = reversals;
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
        return toDetailDto(ownOrder(id));
    }

    /**
     * S12. El documento se pide por su id y el de la orden, y la orden tiene que ser de la tienda del {@code Host}: un
     * id de otra orden u otra tienda es el mismo 404 que uno que no existe.
     */
    @Override
    @Transactional(readOnly = true)
    public PosDocumentPdf getPosDocumentPdf(Long orderId, Long documentId) {
        Order order = ownOrder(orderId);
        OrderPosDocument document = posDocumentRepository.findByIdAndOrderId(documentId, order.getId())
                .orElseThrow(() -> new NoSuchElementException("Documento " + documentId + " no encontrado"));
        OrderPosDocumentPdf pdf = posDocumentPdfRepository.findById(document.getId())
                .orElseThrow(() -> new NoSuchElementException("El documento " + documentId + " no tiene PDF"));
        return new PosDocumentPdf(pdf.getContent(), pdfFileName(order.getOrderNumber(), document));
    }

    /** Contrato v2 §9. Mismas reglas que {@link #getPosDocumentPdf}: orden de la tienda, documento de la orden. */
    @Override
    @Transactional(readOnly = true)
    public PosDocumentPdf getCreditNotePdf(Long orderId, Long documentId, int reversalSeq) {
        Order order = ownOrder(orderId);
        OrderPosDocument document = posDocumentRepository.findByIdAndOrderId(documentId, order.getId())
                .orElseThrow(() -> new NoSuchElementException("Documento " + documentId + " no encontrado"));
        byte[] content = creditNotePdfStore.read(document.getId(), reversalSeq)
                .orElseThrow(() -> new NoSuchElementException("La nota " + reversalSeq + " no tiene PDF"));
        Long folio = creditNotePdfStore.storedFolio(document.getId(), reversalSeq).orElse(null);
        String safeOrder = order.getOrderNumber() == null ? "orden"
                : order.getOrderNumber().replaceAll("[^A-Za-z0-9-]", "");
        return new PosDocumentPdf(content, "nota-credito-61-" + folio + "-" + safeOrder + ".pdf");
    }

    static String pdfFileName(String orderNumber, OrderPosDocument document) {
        String safeOrder = orderNumber == null ? "orden" : orderNumber.replaceAll("[^A-Za-z0-9-]", "");
        return "documento-" + document.getDocType() + "-" + document.getFolio() + "-" + safeOrder + ".pdf";
    }

    private Order ownOrder(Long id) {
        return orderRepository.findById(id)
                .filter(o -> o.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Order " + id + " not found"));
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
        Map<Long, OrderReversalService.Remaining> refundable = reversals.remainingByItem(order);
        List<AdminOrderItemDto> items = order.getItems().stream()
                .map(item -> toItemDto(item, order.isStockShortage(), refundable.get(item.getId())))
                .toList();
        List<OrderRefundDto> refunds = refundRepository.findByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                .map(this::toRefundDto)
                .toList();

        return new AdminOrderDetailDto(
                order.getId(), order.getOrderNumber(),
                order.getCustomer() != null ? order.getCustomer().getId() : null,
                order.getCustomerEmail(), order.getCustomerFirstName(), order.getCustomerLastName(), order.getCustomerPhone(),
                order.getBuyerTaxId(),
                order.getStatus().name(), order.getPaymentStatus().name(), order.getFulfillmentStatus().name(),
                order.getSubtotal(), order.getDiscountAmount(), order.getShippingCost(), order.getTaxAmount(), order.getTotal(),
                order.getPaymentMethod() == null ? null : order.getPaymentMethod().name(), order.getTrackingNumber(), order.getTrackingUrl(),
                toAddressDto(order.getShippingAddress()), toAddressDto(order.getBillingAddress()),
                order.getShippingRegion(), order.getShippingCommune(), order.getShippingPostalCode(),
                order.getCustomerNotes(), order.getNotes(), items,
                order.getCreatedAt(), order.getShippedAt(), order.getDeliveredAt(),
                refundRepository.totalRefunded(order.getId()), refunds, order.isStockShortage(),
                order.isTaxIncluded(), order.getShippingMethod(), order.isPickup(), order.getDeliveryDate(),
                posDocuments(order.getId()),
                reversals.remainingShipping(order)
        );
    }

    private List<OrderPosDocumentDto> posDocuments(Long orderId) {
        List<OrderPosDocument> documents = posDocumentRepository.findByOrderIdOrderByCompanyIdAsc(orderId);
        if (documents.isEmpty()) {
            return List.of();
        }
        List<Long> ids = documents.stream().map(OrderPosDocument::getId).toList();
        Set<Long> withPdf = new HashSet<>(posDocumentPdfRepository.findDocumentIdsWithPdf(ids));
        Set<String> notesWithPdf = creditNotePdfStore.available(ids);
        Map<Long, List<OrderPosCreditNoteDto>> notes = creditNoteRepository.findByDocumentIdInOrderByReversalSeqAsc(ids)
                .stream().collect(java.util.stream.Collectors.groupingBy(n -> n.getDocument().getId(),
                        java.util.stream.Collectors.mapping(n -> new OrderPosCreditNoteDto(n.getId(),
                                n.getReversalSeq(), n.getFolio(), n.getStatus(), n.getTotal(), n.getSiiStatus(),
                                n.getIssuedAt(), n.getErrorMessage(),
                                n.getFolio() != null && notesWithPdf.contains(org.uvo.uvostore.service.pos
                                        .PosCreditNotePdfStore.availableKey(n.getDocument().getId(),
                                                n.getReversalSeq(), n.getFolio()))),
                                java.util.stream.Collectors.toList())));
        return documents.stream().map(d -> toPosDocumentDto(d, withPdf.contains(d.getId()),
                notes.getOrDefault(d.getId(), List.of()))).toList();
    }

    private static OrderPosDocumentDto toPosDocumentDto(OrderPosDocument d, boolean pdfAvailable,
                                                        List<OrderPosCreditNoteDto> creditNotes) {
        return new OrderPosDocumentDto(d.getId(), d.getCompanyId(), d.getSaleId(),
                d.getDocType() == null ? null : d.getDocType().intValue(),
                d.getExpectedType() == null ? null : d.getExpectedType().intValue(),
                d.getFolio(), d.getStatus().name(), d.getSiiStatus(), d.getIssuedAt(), d.getErrorMessage(),
                d.getUpdatedAt(), pdfAvailable, creditNotes);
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

    private AdminOrderItemDto toItemDto(OrderItem item, boolean orderShortage, OrderReversalService.Remaining refundable) {
        // GAP-03. Una línea sin marca de stock no siempre es una que falta: un producto sin manageStock nunca se
        // descuenta. Y si la orden ya no está bloqueada (se liberó), ninguna falta para el panel.
        boolean missing = orderShortage && !item.isStockApplied()
                && (item.getVariation() != null || item.getProduct().isManageStock());
        return new AdminOrderItemDto(
                item.getId(), item.getProduct().getId(), item.getProductName(), item.getProductSku(),
                item.getVariation() != null ? item.getVariation().getId() : null,
                item.getQuantity(), item.getPrice(), item.getSubtotal(), missing,
                refundable == null ? item.getQuantity() : refundable.quantity(),
                refundable == null ? java.math.BigDecimal.ZERO : refundable.amount()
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
