package org.uvo.uvostore.service.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.uvo.uvostore.config.RecoveryModePolicy;
import org.uvo.uvostore.entity.mail.StoreMailSettings;
import org.uvo.uvostore.entity.mail.StoreMailSubscription;
import org.uvo.uvostore.entity.mail.enums.StoreMailMode;
import org.uvo.uvostore.repository.StoreMailSettingsRepository;
import org.uvo.uvostore.repository.StoreMailSubscriptionRepository;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.repository.StoreSettingsRepository;
import org.uvo.uvostore.service.outbox.EmailDraft;

import java.io.UnsupportedEncodingException;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/**
 * V56. Envía un correo de una tienda a un comprador por el servicio que la tienda eligió: su SMTP, el de la plataforma
 * (con cuota mensual) o ninguno. V65: sin servicio propio, sale por el correo gratuito de la plataforma si ROOT lo
 * tiene encendido y la tienda no está excluida, hasta el límite del mes ({@link FreeMailService}). Los correos de acceso al panel no pasan por aquí: salen por {@code EmailService}.
 *
 * <p>Lanza {@link MailException} si el envío falla, como {@code EmailService.deliver}, para que el outbox decida si
 * reintenta. Lo que no depende del envío sino de la configuración vuelve como {@link Result}.
 */
@Service
public class StoreMailer {

    private static final Logger log = LoggerFactory.getLogger(StoreMailer.class);

    /** En {@code last_error} de lo omitido porque la tienda no tiene servicio de correo. */
    public static final String NOT_CONFIGURED = "La tienda no tiene servicio de correo configurado";

    private final StoreMailSettingsRepository settingsRepository;
    private final StoreMailSubscriptionRepository subscriptionRepository;
    private final StoreRepository storeRepository;
    private final SmtpSenderFactory senderFactory;
    private final SmtpEndpointGuard guard;
    private final JavaMailSender platformSender;
    private final StoreMailPolicy policy;
    private final StoreMailUsage usage;
    private final MailPeriods periods;
    private final RecoveryModePolicy recoveryMode;
    private final FreeMailService freeMail;
    private final StoreSettingsRepository storeSettingsRepository;
    private final Clock clock;

    public StoreMailer(StoreMailSettingsRepository settingsRepository,
                       StoreMailSubscriptionRepository subscriptionRepository, StoreRepository storeRepository,
                       SmtpSenderFactory senderFactory, SmtpEndpointGuard guard, JavaMailSender platformSender,
                       StoreMailPolicy policy, StoreMailUsage usage, MailPeriods periods,
                       RecoveryModePolicy recoveryMode, FreeMailService freeMail,
                       StoreSettingsRepository storeSettingsRepository) {
        this.settingsRepository = settingsRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.storeRepository = storeRepository;
        this.senderFactory = senderFactory;
        this.guard = guard;
        this.platformSender = platformSender;
        this.policy = policy;
        this.usage = usage;
        this.periods = periods;
        this.recoveryMode = recoveryMode;
        this.freeMail = freeMail;
        this.storeSettingsRepository = storeSettingsRepository;
        this.clock = Clock.systemUTC();
    }

    public Result deliver(Long storeId, EmailDraft draft) {
        // IMP-09: en una restauración aislada no sale nada, tampoco por el SMTP de una tienda.
        recoveryMode.requireInactive("el envío de correo");
        StoreMailSettings settings = settingsRepository.findById(storeId).orElse(null);
        StoreMailMode mode = settings == null ? StoreMailMode.NONE : settings.getMode();
        return switch (mode) {
            case NONE -> viaFree(storeId, settings, draft);
            case OWN_SMTP -> viaOwnSmtp(storeId, settings, draft);
            case PLATFORM -> viaPlatform(storeId, settings, draft);
        };
    }

    /** La suscripción vigente ahora, si hay: la última contratada que siga vigente. */
    public Optional<StoreMailSubscription> effectiveSubscription(Long storeId) {
        Instant now = clock.instant();
        return subscriptionRepository.findByStoreIdOrderByStartedAtDescIdDesc(storeId).stream()
                .filter(s -> s.isEffectiveAt(now))
                .findFirst();
    }

    private Result viaOwnSmtp(Long storeId, StoreMailSettings settings, EmailDraft draft) {
        try {
            Optional<String> violation = guard.violation(settings.getSmtpHost(), settings.getSmtpPort(),
                    settings.getSmtpSecurity());
            if (violation.isPresent()) {
                return Result.unavailable(violation.get());
            }
        } catch (UnknownHostException e) {
            return Result.retryable("No se encontró el servidor SMTP " + settings.getSmtpHost());
        }
        JavaMailSender sender = senderFactory.create(settings);
        String name = senderName(storeId, settings);
        send(sender, draft, settings.getFromEmail(), name, settings.getReplyTo());
        log.info("Correo de tienda enviado store_id={} via=own_smtp subject={}", storeId, draft.subject());
        return Result.sent();
    }

    private Result viaPlatform(Long storeId, StoreMailSettings settings, EmailDraft draft) {
        Optional<StoreMailSubscription> subscription = effectiveSubscription(storeId);
        if (subscription.isEmpty()) {
            return Result.unavailable("La tienda no tiene vigente el servicio de correo de la plataforma. "
                    + "Contrata un plan o configura tu propio servidor en «Correo».");
        }
        if (!policy.platformConfigured()) {
            // Desarrollo sin SMTP: lo mismo que hacía EmailService, omitir sin fallar.
            return Result.skipped("smtp-not-configured");
        }
        int quota = subscription.get().getMonthlyQuota();
        String period = periods.keyOf(clock.instant());
        if (!usage.claim(storeId, period, quota)) {
            return Result.unavailable("Se agotó la cuota del servicio de correo de este mes (" + quota
                    + " correos). Cambia a un plan mayor o espera al mes siguiente.");
        }
        String name = senderName(storeId, settings);
        String replyTo = settings.getReplyTo() != null ? settings.getReplyTo() : settings.getFromEmail();
        try {
            send(platformSender, draft, platformFromAddress(settings), name, replyTo);
        } catch (MailException e) {
            usage.release(storeId, period);
            throw e;
        }
        log.info("Correo de tienda enviado store_id={} via=platform period={} subject={}", storeId, period,
                draft.subject());
        return Result.sent();
    }

    /**
     * V65. El correo gratuito de la plataforma, para una tienda sin servicio propio. Apagado o con la tienda excluida
     * es lo de siempre: omitido, como si no hubiera servicio. Pasado el límite del mes, falla, para que la tienda lo vea
     * en «Envíos fallidos» y lo reintente cuando tenga servicio o el mes siguiente.
     */
    private Result viaFree(Long storeId, StoreMailSettings settings, EmailDraft draft) {
        FreeMailService.Config config = freeMail.config();
        if (!config.enabled() || freeMail.excluded(storeId)) {
            return Result.skipped(NOT_CONFIGURED);
        }
        if (!policy.platformConfigured()) {
            return Result.skipped("smtp-not-configured");
        }
        String period = periods.keyOf(clock.instant());
        if (!usage.claimFree(storeId, period, config.monthlyLimit())) {
            return Result.unavailable("La tienda llegó al límite de " + config.monthlyLimit()
                    + " correos gratuitos de este mes. Configura tu propio servidor o contrata un plan en «Correo», "
                    + "o espera al mes siguiente.");
        }
        String name = settings == null ? null : senderNameOrNull(settings);
        if (name == null) {
            name = storeRepository.findById(storeId).map(store -> store.getName()).orElse(null);
        }
        String replyTo = freeReplyTo(storeId, settings);
        try {
            send(platformSender, draft, settings == null ? policy.platformFrom() : platformFromAddress(settings), name,
                    replyTo);
        } catch (MailException e) {
            usage.releaseFree(storeId, period);
            throw e;
        }
        log.info("Correo de tienda enviado store_id={} via=free period={} subject={}", storeId, period,
                draft.subject());
        return Result.sent();
    }

    /** A quién responde el comprador: lo que la tienda dejó en «Correo», o el correo de contacto de la tienda. */
    private String freeReplyTo(Long storeId, StoreMailSettings settings) {
        if (settings != null && settings.getReplyTo() != null && !settings.getReplyTo().isBlank()) {
            return settings.getReplyTo();
        }
        if (settings != null && settings.getFromEmail() != null && !settings.getFromEmail().isBlank()) {
            return settings.getFromEmail();
        }
        return storeSettingsRepository.findByStoreId(storeId)
                .map(s -> s.getContactEmail())
                .filter(email -> !email.isBlank())
                .orElse(null);
    }

    private static String senderNameOrNull(StoreMailSettings settings) {
        return settings.getFromName() != null && !settings.getFromName().isBlank() ? settings.getFromName() : null;
    }

    /**
     * Con el dominio de la tienda ya verificado por el panel de dominios (SPF/DKIM del servicio), firma como ese
     * dominio; si no, con la dirección de la plataforma, y la tienda se ve en el nombre y en Reply-To.
     */
    String platformFromAddress(StoreMailSettings settings) {
        if (settings.getSenderDomain() != null && settings.getSenderDomainVerifiedAt() != null) {
            return policy.platformLocalPart() + "@" + settings.getSenderDomain();
        }
        return policy.platformFrom();
    }

    private String senderName(Long storeId, StoreMailSettings settings) {
        if (settings.getFromName() != null && !settings.getFromName().isBlank()) {
            return settings.getFromName();
        }
        return storeRepository.findById(storeId).map(store -> store.getName()).orElse(null);
    }

    private static void send(JavaMailSender sender, EmailDraft draft, String from, String fromName, String replyTo) {
        MimeMessage message = sender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, draft.hasAttachment(), "UTF-8");
            if (fromName != null) {
                helper.setFrom(from, fromName);
            } else {
                helper.setFrom(from);
            }
            if (replyTo != null && !replyTo.isBlank()) {
                helper.setReplyTo(replyTo);
            }
            helper.setTo(draft.to());
            helper.setSubject(draft.subject());
            helper.setText(draft.body(), false);
            if (draft.hasAttachment()) {
                helper.addAttachment(draft.attachmentName(), new ByteArrayResource(draft.attachmentContent()),
                        "application/pdf");
            }
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new MailPreparationException("No se pudo armar el correo", e);
        }
        sender.send(message);
    }

    public record Result(Outcome outcome, String reason) {

        public enum Outcome {
            SENT,
            /** No hay que enviarlo (la tienda no tiene servicio): queda omitido. */
            SKIPPED,
            /** La tienda eligió enviar y su configuración no lo permite: queda fallido, para verlo y reintentar. */
            UNAVAILABLE,
            /** Algo pasajero antes de intentar el envío. */
            RETRYABLE
        }

        public static Result sent() {
            return new Result(Outcome.SENT, null);
        }

        public static Result skipped(String reason) {
            return new Result(Outcome.SKIPPED, reason);
        }

        public static Result unavailable(String reason) {
            return new Result(Outcome.UNAVAILABLE, reason);
        }

        public static Result retryable(String reason) {
            return new Result(Outcome.RETRYABLE, reason);
        }
    }
}
