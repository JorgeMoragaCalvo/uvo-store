package org.uvo.uvostore.service.outbox;

import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.service.mail.StoreMailer;

/** S12. La boleta al comprador, por el servicio de correo de la tienda (V49). */
@Component
public class SaleDocumentEmailHandler extends EmailOutboxHandler {

    private final SaleDocumentEmailComposer composer;

    public SaleDocumentEmailHandler(SaleDocumentEmailComposer composer, StoreMailer storeMailer) {
        super(storeMailer);
        this.composer = composer;
    }

    @Override
    public OutboxType type() {
        return OutboxType.SALE_DOCUMENT_EMAIL;
    }

    @Override
    protected EmailDraft compose(OutboxMessage message) {
        Long folio = OutboxService.saleDocumentEmailFolio(message.getDedupKey());
        if (folio == null || message.getOrder() == null || message.getCompanyId() == null) {
            return EmailDraft.skip("Fila sin orden, empresa o folio");
        }
        return composer.compose(message.getOrder().getId(), message.getCompanyId(), folio);
    }
}
