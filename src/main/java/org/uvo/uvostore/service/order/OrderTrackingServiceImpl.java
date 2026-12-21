package org.uvo.uvostore.service.order;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.OrderPosCreditNote;
import org.uvo.uvostore.entity.order.OrderPosDocument;
import org.uvo.uvostore.entity.order.enums.PosDocumentStatus;
import org.uvo.uvostore.repository.OrderPosCreditNoteRepository;
import org.uvo.uvostore.repository.OrderPosDocumentRepository;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.security.TenantContext;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Service
public class OrderTrackingServiceImpl implements OrderTrackingService {

    private final OrderRepository orderRepository;
    private final OrderPosDocumentRepository posDocumentRepository;
    private final OrderPosCreditNoteRepository creditNoteRepository;

    public OrderTrackingServiceImpl(OrderRepository orderRepository,
                                    OrderPosDocumentRepository posDocumentRepository,
                                    OrderPosCreditNoteRepository creditNoteRepository) {
        this.orderRepository = orderRepository;
        this.posDocumentRepository = posDocumentRepository;
        this.creditNoteRepository = creditNoteRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public OrderTrackingDto track(String orderNumber) {
        Order order = orderRepository.findByOrderNumber(orderNumber)
                .filter(o -> o.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Order " + orderNumber + " not found"));

        return new OrderTrackingDto(
                order.getOrderNumber(),
                order.getStatus().name().toLowerCase(),
                order.getPaymentStatus().name().toLowerCase(),
                order.getFulfillmentStatus().name().toLowerCase(),
                order.getTrackingNumber(),
                order.getTrackingUrl(),
                order.getTotal(),
                order.getItems().size(),
                order.getCreatedAt(),
                order.getShippedAt(),
                order.getDeliveredAt(),
                order.getShippingMethod(),
                order.isPickup(),
                order.isPickup() ? order.getShippingMethodRef().getDescription() : null,
                order.getDeliveryDate(),
                documents(order.getId())
        );
    }

    private List<OrderTrackingDocumentDto> documents(Long orderId) {
        List<OrderPosDocument> documents = posDocumentRepository.findByOrderIdOrderByCompanyIdAsc(orderId);
        if (documents.isEmpty()) {
            return List.of();
        }
        Map<Long, List<OrderTrackingCreditNoteDto>> notes = creditNoteRepository
                .findByDocumentIdInOrderByReversalSeqAsc(documents.stream().map(OrderPosDocument::getId).toList())
                .stream().collect(Collectors.groupingBy(n -> n.getDocument().getId(),
                        Collectors.mapping(OrderTrackingServiceImpl::toTrackingCreditNote, Collectors.toList())));
        return documents.stream().map(d -> toTrackingDocument(d, notes.getOrDefault(d.getId(), List.of()))).toList();
    }

    /** Como el documento: un ERROR se ve como PENDIENTE, sin folio ni motivo. */
    static OrderTrackingCreditNoteDto toTrackingCreditNote(OrderPosCreditNote n) {
        boolean failed = PosDocumentStatus.ERROR.name().equals(n.getStatus());
        return new OrderTrackingCreditNoteDto(failed ? null : n.getFolio(),
                failed ? PosDocumentStatus.PENDIENTE.name() : n.getStatus(), n.getTotal(),
                failed ? null : n.getIssuedAt());
    }

    /** S12. Sin el motivo de un error ni la empresa; un ERROR se ve como PENDIENTE (ver OrderTrackingDocumentDto). */
    static OrderTrackingDocumentDto toTrackingDocument(OrderPosDocument d, List<OrderTrackingCreditNoteDto> notes) {
        boolean failed = d.getStatus() == PosDocumentStatus.ERROR;
        return new OrderTrackingDocumentDto(
                failed || d.getDocType() == null ? null : d.getDocType().intValue(),
                failed ? null : d.getFolio(),
                failed ? PosDocumentStatus.PENDIENTE.name() : d.getStatus().name(),
                failed ? null : d.getIssuedAt(), notes);
    }
}
