package org.uvo.uvostore.entity.mail.enums;

/** V49. Cómo se protege la conexión con el SMTP propio de la tienda. */
public enum SmtpSecurity {
    /** Puerto de envío (587) que pasa a TLS; se exige, no se negocia. */
    STARTTLS,
    /** TLS desde el primer byte (465). */
    SSL,
    /** Sin cifrar: solo con {@code app.mail.store-smtp.allow-local-relay} (desarrollo y E2E). */
    NONE
}
