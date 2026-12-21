package org.uvo.uvostore.service.mail;

import org.uvo.uvostore.entity.mail.enums.SmtpSecurity;
import org.uvo.uvostore.entity.mail.enums.StoreMailMode;

import java.util.List;

/**
 * V56. Lo que muestra «Correo» en el panel. Nunca lleva la contraseña del SMTP: solo si hay una guardada.
 *
 * @param usedThisMonth correos enviados este mes por el servicio de la plataforma
 * @param senderDomain  el dominio con que firma el servicio de la plataforma, si el panel de dominios ya lo verificó
 * @param localRelayAllowed {@code app.mail.store-smtp.allow-local-relay}: el panel ofrece «sin cifrar» (desarrollo y E2E)
 * @param freeService V65: el correo gratuito de la plataforma, que usa la tienda en modo NONE si está disponible
 */
public record StoreMailDto(StoreMailMode mode, String smtpHost, Integer smtpPort, SmtpSecurity smtpSecurity,
                           String smtpUsername, boolean smtpPasswordSet, String fromEmail, String fromName,
                           String replyTo, boolean sendSaleDocument, String senderDomain,
                           MailSubscriptionDto subscription, String period, int usedThisMonth,
                           List<MailPlanDto> plans, boolean platformAvailable, boolean localRelayAllowed,
                           FreeMailService.StoreStatus freeService) {
}
