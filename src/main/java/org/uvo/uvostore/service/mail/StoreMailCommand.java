package org.uvo.uvostore.service.mail;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.uvo.uvostore.entity.mail.enums.SmtpSecurity;
import org.uvo.uvostore.entity.mail.enums.StoreMailMode;

/**
 * V49. Lo que guarda el panel. La contraseña vacía o ausente conserva la guardada (el panel nunca la rellena); sin
 * usuario, el servidor se usa sin autenticación y la contraseña se borra.
 *
 * <p>{@code sendSaleDocument} es {@code Boolean} por la misma razón que en GAP-18: un cliente que no lo manda deja el
 * valor por defecto (encendido) en lugar de un 400.
 */
public record StoreMailCommand(
        @NotNull StoreMailMode mode,
        @Size(max = 253) String smtpHost,
        Integer smtpPort,
        SmtpSecurity smtpSecurity,
        @Size(max = 255) String smtpUsername,
        @Size(max = 500) String smtpPassword,
        @Email @Size(max = 255) String fromEmail,
        @Size(max = 120) String fromName,
        @Email @Size(max = 255) String replyTo,
        Boolean sendSaleDocument) {
}
