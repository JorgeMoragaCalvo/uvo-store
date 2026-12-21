package org.uvo.uvostore.service.outbox;

/**
 * PROD-13b. Un correo listo para enviar, en valores planos para que cruce la frontera de la transacción de
 * lectura sin arrastrar nada perezoso. O el motivo por el que ya no hay que enviarlo.
 *
 * <p>V56: puede llevar un adjunto (la boleta en PDF).
 */
public record EmailDraft(String to, String subject, String body, String skipReason,
                         String attachmentName, byte[] attachmentContent) {

    public static EmailDraft of(String to, String subject, String body) {
        return new EmailDraft(to, subject, body, null, null, null);
    }

    public static EmailDraft withAttachment(String to, String subject, String body, String name, byte[] content) {
        return new EmailDraft(to, subject, body, null, name, content);
    }

    public static EmailDraft skip(String reason) {
        return new EmailDraft(null, null, null, reason, null, null);
    }

    public boolean skipped() {
        return skipReason != null;
    }

    public boolean hasAttachment() {
        return attachmentContent != null && attachmentContent.length > 0;
    }
}
