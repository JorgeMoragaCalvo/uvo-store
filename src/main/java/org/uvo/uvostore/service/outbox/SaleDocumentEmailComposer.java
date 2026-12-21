package org.uvo.uvostore.service.outbox;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.mail.StoreMailSettings;
import org.uvo.uvostore.entity.mail.enums.StoreMailMode;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.OrderPosDocument;
import org.uvo.uvostore.entity.order.OrderPosDocumentPdf;
import org.uvo.uvostore.entity.order.enums.PosDocumentStatus;
import org.uvo.uvostore.repository.OrderPosDocumentPdfRepository;
import org.uvo.uvostore.repository.OrderPosDocumentRepository;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.StoreMailSettingsRepository;
import org.uvo.uvostore.service.report.ReportZone;

import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * S12, contrato v2 punto abierto 5. El correo de la boleta al comprador, con el PDF adjunto. Lo envía la tienda, por su
 * servicio de correo, y solo si lo tiene encendido («Enviar la boleta al comprador»).
 *
 * <p>Se arma al enviarlo, en una transacción de lectura, con lo que haya en ese momento: si el documento ya no está
 * emitido con ese folio (se anuló, llegó otro) el correo se omite. Si el PDF todavía no llega del POS, falla y el
 * despachador lo reintenta más tarde.
 */
@Component
public class SaleDocumentEmailComposer {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private final OrderRepository orderRepository;
    private final OrderPosDocumentRepository documentRepository;
    private final OrderPosDocumentPdfRepository pdfRepository;
    private final StoreMailSettingsRepository mailSettingsRepository;
    private final ReportZone zone;

    public SaleDocumentEmailComposer(OrderRepository orderRepository, OrderPosDocumentRepository documentRepository,
                                     OrderPosDocumentPdfRepository pdfRepository,
                                     StoreMailSettingsRepository mailSettingsRepository, ReportZone zone) {
        this.orderRepository = orderRepository;
        this.documentRepository = documentRepository;
        this.pdfRepository = pdfRepository;
        this.mailSettingsRepository = mailSettingsRepository;
        this.zone = zone;
    }

    @Transactional(readOnly = true)
    public EmailDraft compose(Long orderId, Long companyId, long folio) {
        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null) {
            return EmailDraft.skip("La orden ya no existe");
        }
        StoreMailSettings settings = mailSettingsRepository.findById(order.getStore().getId()).orElse(null);
        if (settings == null || settings.getMode() == StoreMailMode.NONE) {
            return EmailDraft.skip(org.uvo.uvostore.service.mail.StoreMailer.NOT_CONFIGURED);
        }
        if (!settings.isSendSaleDocument()) {
            return EmailDraft.skip("La tienda no envía la boleta por correo");
        }
        OrderPosDocument document = documentRepository.findByOrderIdAndCompanyId(orderId, companyId).orElse(null);
        if (document == null || document.getStatus() != PosDocumentStatus.EMITIDO
                || !Objects.equals(document.getFolio(), folio)) {
            return EmailDraft.skip("El documento ya no está emitido con el folio " + folio);
        }
        OrderPosDocumentPdf pdf = pdfRepository.findById(document.getId())
                .orElseThrow(() -> new IllegalStateException("El PDF del documento todavía no llega del POS"));

        String label = label(document.getDocType());
        String subject = label + " N° " + folio + " de tu compra " + order.getOrderNumber();
        return EmailDraft.withAttachment(order.getCustomerEmail(), subject, body(order, document, label),
                fileName(document.getDocType(), folio), pdf.getContent());
    }

    String body(Order order, OrderPosDocument document, String label) {
        StringBuilder sb = new StringBuilder();
        sb.append("Hola ").append(order.getCustomerFirstName()).append(",\n\n");
        sb.append("Adjuntamos tu ").append(label.toLowerCase()).append(" N° ").append(document.getFolio())
                .append(" de la compra ").append(order.getOrderNumber()).append(" en ")
                .append(order.getStore().getName()).append(".\n\n");
        sb.append("Total: $").append(order.getTotal()).append("\n");
        if (document.getIssuedAt() != null) {
            sb.append("Fecha de emisión: ").append(DATE.withZone(zone.zone()).format(document.getIssuedAt()))
                    .append("\n");
        }
        sb.append("\nGuarda este correo: es el respaldo de tu compra.\n\n").append(order.getStore().getName());
        return sb.toString();
    }

    static String label(Short docType) {
        if (docType == null) {
            return "Comprobante de venta";
        }
        return switch (docType) {
            case 39 -> "Boleta electrónica";
            case 41 -> "Boleta exenta electrónica";
            default -> "Comprobante de venta";
        };
    }

    static String fileName(Short docType, long folio) {
        return (docType != null && (docType == 39 || docType == 41) ? "boleta-" : "comprobante-") + folio + ".pdf";
    }
}
