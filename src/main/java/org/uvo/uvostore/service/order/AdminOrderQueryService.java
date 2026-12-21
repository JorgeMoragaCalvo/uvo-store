package org.uvo.uvostore.service.order;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface AdminOrderQueryService {
    Page<AdminOrderSummaryDto> search(AdminOrderSearchCriteria criteria, Pageable pageable);
    AdminOrderStatsDto getStats();
    AdminOrderDetailDto getById(Long id);

    /** S12. El PDF de un documento del POS de la orden; {@code NoSuchElementException} si no hay. */
    PosDocumentPdf getPosDocumentPdf(Long orderId, Long documentId);

    /** Contrato v2 §9. El PDF de la nota de crédito {@code reversalSeq} de ese documento; igual si no hay. */
    PosDocumentPdf getCreditNotePdf(Long orderId, Long documentId, int reversalSeq);

    record PosDocumentPdf(byte[] content, String fileName) {
    }
}
