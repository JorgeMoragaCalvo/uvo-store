package org.uvo.uvostore.service.pos;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.order.OrderPosDocument;
import org.uvo.uvostore.repository.OrderPosDocumentPdfRepository;
import org.uvo.uvostore.repository.OrderPosDocumentRepository;
import org.uvo.uvostore.security.UvoHmac;

import java.util.Optional;

/**
 * S12, contrato v2 §6.7. Las dos transacciones cortas de la descarga del PDF, a cada lado de la llamada al POS (el
 * patrón de PROD-13b: ninguna conexión de Hikari tomada mientras se espera la red).
 */
@Component
public class PosSaleDocumentPdfStore {

    /** Qué hacer con una fila: pedir el PDF de {@code documentId}, u omitirla por {@code reason}. */
    public record Target(Long documentId, String reason) {
        public boolean fetch() {
            return documentId != null;
        }
    }

    private final OrderPosDocumentRepository documentRepository;
    private final OrderPosDocumentPdfRepository pdfRepository;

    public PosSaleDocumentPdfStore(OrderPosDocumentRepository documentRepository,
                                   OrderPosDocumentPdfRepository pdfRepository) {
        this.documentRepository = documentRepository;
        this.pdfRepository = pdfRepository;
    }

    @Transactional(readOnly = true)
    public Target target(Long orderId, Long companyId, int version) {
        Optional<OrderPosDocument> found = documentRepository.findByOrderIdAndCompanyId(orderId, companyId);
        if (found.isEmpty()) {
            return new Target(null, "La orden no tiene documento de esa empresa");
        }
        OrderPosDocument document = found.get();
        if (document.getDocumentVersion() > version) {
            return new Target(null, "El documento cambió a la versión " + document.getDocumentVersion()
                    + "; esa versión trae su propio PDF si corresponde");
        }
        if (!PosSaleDocumentService.hasPdf(document.getStatus().name(), document.getFolio())) {
            return new Target(null, "El documento está " + document.getStatus() + ": no tiene PDF");
        }
        Optional<Integer> stored = pdfRepository.findVersionByDocumentId(document.getId());
        if (stored.isPresent() && stored.get() >= version) {
            return new Target(null, "El PDF de esa versión ya está guardado");
        }
        return new Target(document.getId(), null);
    }

    /** @return si quedó guardado; false si mientras tanto se guardó el de una versión mayor */
    @Transactional
    public boolean save(Long documentId, int version, byte[] pdf) {
        return pdfRepository.upsertIfNotOlder(documentId, version, pdf, UvoHmac.sha256Hex(pdf), pdf.length) == 1;
    }
}
