package org.uvo.uvostore.service.outbox;

import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.service.mail.StoreMailer;

/**
 * PROD-13b. La invitación a crear cuenta de un comprador invitado (F24); ocupa el lugar de
 * {@code CustomerInvitationEmailListener}.
 */
@Component
public class CustomerInvitationEmailHandler extends EmailOutboxHandler {

    private final OrderEmailComposer composer;

    public CustomerInvitationEmailHandler(OrderEmailComposer composer, StoreMailer storeMailer) {
        super(storeMailer);
        this.composer = composer;
    }

    @Override
    public OutboxType type() {
        return OutboxType.CUSTOMER_INVITATION_EMAIL;
    }

    @Override
    protected EmailDraft compose(OutboxMessage message) {
        return composer.customerInvitation(message.getOrder().getId());
    }
}
