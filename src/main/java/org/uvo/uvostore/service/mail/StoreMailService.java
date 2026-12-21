package org.uvo.uvostore.service.mail;

import org.springframework.mail.MailException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.mail.MailPlan;
import org.uvo.uvostore.entity.mail.StoreMailSettings;
import org.uvo.uvostore.entity.mail.StoreMailSubscription;
import org.uvo.uvostore.entity.mail.enums.MailSubscriptionStatus;
import org.uvo.uvostore.entity.mail.enums.SmtpSecurity;
import org.uvo.uvostore.entity.mail.enums.StoreMailMode;
import org.uvo.uvostore.repository.MailPlanRepository;
import org.uvo.uvostore.repository.StoreMailSettingsRepository;
import org.uvo.uvostore.repository.StoreMailSubscriptionRepository;
import org.uvo.uvostore.security.AuthPrincipal;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;
import org.uvo.uvostore.service.outbox.EmailDraft;

import java.net.UnknownHostException;
import java.time.Instant;
import java.util.Optional;

/**
 * V56. «Correo» en el panel de la tienda: con qué servicio salen sus correos a los compradores, y el plan del servicio
 * de la plataforma si lo contrata. Toda tienda parte sin servicio ({@code NONE}).
 */
@Service
public class StoreMailService {

    private final StoreMailSettingsRepository settingsRepository;
    private final StoreMailSubscriptionRepository subscriptionRepository;
    private final MailPlanRepository planRepository;
    private final StoreMailer mailer;
    private final SmtpEndpointGuard guard;
    private final StoreMailPolicy policy;
    private final StoreMailUsage usage;
    private final MailPeriods periods;
    private final AuditTrail auditTrail;
    private final FreeMailService freeMail;

    public StoreMailService(StoreMailSettingsRepository settingsRepository,
                            StoreMailSubscriptionRepository subscriptionRepository, MailPlanRepository planRepository,
                            StoreMailer mailer, SmtpEndpointGuard guard, StoreMailPolicy policy, StoreMailUsage usage,
                            MailPeriods periods, AuditTrail auditTrail, FreeMailService freeMail) {
        this.settingsRepository = settingsRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.planRepository = planRepository;
        this.mailer = mailer;
        this.guard = guard;
        this.policy = policy;
        this.usage = usage;
        this.periods = periods;
        this.auditTrail = auditTrail;
        this.freeMail = freeMail;
    }

    @Transactional(readOnly = true)
    public StoreMailDto get() {
        Long storeId = TenantContext.requireStoreId();
        return dto(storeId, settingsRepository.findById(storeId).orElseGet(() -> StoreMailSettings.empty(storeId)));
    }

    @Transactional
    public StoreMailDto update(StoreMailCommand command) {
        Long storeId = TenantContext.requireStoreId();
        StoreMailSettings settings = settingsRepository.findById(storeId)
                .orElseGet(() -> StoreMailSettings.empty(storeId));
        boolean created = settings.getCreatedAt() == null;
        Snapshot before = Snapshot.of(settings);

        String host = trimmed(command.smtpHost());
        String username = trimmed(command.smtpUsername());
        String password = command.smtpPassword() == null || command.smtpPassword().isEmpty()
                ? null : command.smtpPassword();
        boolean passwordSubmitted = password != null;
        String keptPassword = username == null ? null : (passwordSubmitted ? password : settings.getSmtpPassword());
        SmtpSecurity security = command.smtpSecurity();
        String fromEmail = trimmed(command.fromEmail());

        // Se valida antes de tocar la entidad: una gestionada a medio cambiar se escribiría con el siguiente flush.
        if (command.mode() == StoreMailMode.OWN_SMTP) {
            requireOwnSmtp(host, command.smtpPort(), security, username, keptPassword, fromEmail);
        }
        if (command.mode() == StoreMailMode.PLATFORM && mailer.effectiveSubscription(storeId).isEmpty()) {
            throw new BusinessException("Para usar el servicio de correo de la plataforma primero contrata un plan.");
        }

        settings.setMode(command.mode());
        settings.setSmtpHost(host);
        settings.setSmtpPort(command.smtpPort());
        settings.setSmtpSecurity(security);
        settings.setSmtpUsername(username);
        settings.setSmtpPassword(keptPassword);
        settings.setFromEmail(fromEmail);
        settings.setFromName(trimmed(command.fromName()));
        settings.setReplyTo(trimmed(command.replyTo()));
        if (command.sendSaleDocument() != null) {
            settings.setSendSaleDocument(command.sendSaleDocument());
        }
        StoreMailSettings saved = settingsRepository.save(settings);

        Snapshot after = Snapshot.of(saved);
        AuditDiff diff = AuditDiff.create()
                .value("mode", before.mode, after.mode)
                .value("smtpHost", before.host, after.host)
                .value("smtpPort", before.port, after.port)
                .value("smtpSecurity", before.security, after.security)
                .value("smtpUsername", before.username, after.username)
                .value("fromEmail", before.fromEmail, after.fromEmail)
                .value("fromName", before.fromName, after.fromName)
                .value("replyTo", before.replyTo, after.replyTo)
                .value("sendSaleDocument", before.sendSaleDocument, after.sendSaleDocument)
                .secretSubmitted("smtpPassword", before.passwordSet, passwordSubmitted && username != null);
        if (before.passwordSet && keptPassword == null) {
            diff.with("smtpPassword", "cleared");
        }
        if (created || diff.hasChanges()) {
            auditTrail.record(AuditEntry.of(AuditAction.MAIL_SETTINGS_UPDATE, AuditTargetType.STORE, storeId)
                    .details(diff.with("created", created)));
        }
        return dto(storeId, saved);
    }

    /**
     * Manda un correo de prueba al administrador que lo pide, por el servicio guardado. Es síncrono para mostrar en el
     * panel por qué falló. Por el servicio de la plataforma cuenta en la cuota, como cualquier otro.
     */
    public TestResult test() {
        Long storeId = TenantContext.requireStoreId();
        String to = currentAdminEmail();
        EmailDraft draft = EmailDraft.of(to, "Correo de prueba de " + TenantContext.requireCurrent().getName(),
                "Si lees esto, tu tienda ya puede enviar correos a tus compradores con la configuración guardada.");
        try {
            StoreMailer.Result result = mailer.deliver(storeId, draft);
            return switch (result.outcome()) {
                case SENT -> new TestResult(true, "Enviamos un correo de prueba a " + to + ".");
                case SKIPPED, UNAVAILABLE, RETRYABLE -> new TestResult(false, result.reason());
            };
        } catch (MailException e) {
            return new TestResult(false, "El servidor no aceptó el correo: " + rootMessage(e));
        }
    }

    public record TestResult(boolean sent, String message) {
    }

    /**
     * Contrata un plan desde ya: deja de valer el anterior, si lo había, y la tienda pasa a usar el servicio de la
     * plataforma. El cobro mensual lo hace la plataforma con lo que lista {@code GET /api/platform/mail/subscriptions}.
     */
    @Transactional
    public StoreMailDto contract(Long planId) {
        Long storeId = TenantContext.requireStoreId();
        MailPlan plan = planRepository.findById(planId).filter(MailPlan::isActive)
                .orElseThrow(() -> new BusinessException("Ese plan ya no se ofrece."));
        Instant now = Instant.now();
        Optional<StoreMailSubscription> current = mailer.effectiveSubscription(storeId);
        if (current.isPresent() && current.get().getStatus() == MailSubscriptionStatus.ACTIVE
                && current.get().getPlanId().equals(planId)) {
            throw new BusinessException("Ya tienes contratado ese plan.");
        }
        subscriptionRepository.findByStoreIdOrderByStartedAtDescIdDesc(storeId).stream()
                .filter(s -> s.isEffectiveAt(now))
                .forEach(s -> {
                    s.setStatus(MailSubscriptionStatus.CANCELLED);
                    if (s.getCancelledAt() == null) {
                        s.setCancelledAt(now);
                    }
                    s.setEndsAt(now);
                });
        // El índice parcial de V56 exige que la anterior deje de estar ACTIVE antes de insertar la nueva.
        subscriptionRepository.flush();

        StoreMailSubscription subscription = new StoreMailSubscription();
        subscription.setStoreId(storeId);
        subscription.setPlanId(plan.getId());
        subscription.setPlanName(plan.getName());
        subscription.setMonthlyQuota(plan.getMonthlyQuota());
        subscription.setMonthlyPrice(plan.getMonthlyPrice());
        subscription.setStatus(MailSubscriptionStatus.ACTIVE);
        subscription.setStartedAt(now);
        subscriptionRepository.save(subscription);

        StoreMailSettings settings = settingsRepository.findById(storeId)
                .orElseGet(() -> StoreMailSettings.empty(storeId));
        StoreMailMode previousMode = settings.getMode();
        settings.setMode(StoreMailMode.PLATFORM);
        settingsRepository.save(settings);

        auditTrail.record(AuditEntry.of(AuditAction.MAIL_SUBSCRIPTION_UPDATE, AuditTargetType.STORE, storeId)
                .details(AuditDiff.create()
                        .value("plan", current.map(StoreMailSubscription::getPlanName).orElse(null), plan.getName())
                        .value("mode", previousMode.name(), StoreMailMode.PLATFORM.name())
                        .with("operation", "contract")
                        .with("monthlyQuota", plan.getMonthlyQuota())
                        .with("monthlyPrice", plan.getMonthlyPrice())));
        return get();
    }

    /** Cancela el plan al final del mes: hasta entonces sigue enviando. No cambia el modo. */
    @Transactional
    public StoreMailDto cancel() {
        Long storeId = TenantContext.requireStoreId();
        StoreMailSubscription subscription = mailer.effectiveSubscription(storeId)
                .filter(s -> s.getStatus() == MailSubscriptionStatus.ACTIVE)
                .orElseThrow(() -> new BusinessException("No tienes un plan activo que cancelar."));
        Instant now = Instant.now();
        subscription.setStatus(MailSubscriptionStatus.CANCELLED);
        subscription.setCancelledAt(now);
        subscription.setEndsAt(periods.startOfNextMonth(now));
        subscriptionRepository.save(subscription);
        auditTrail.record(AuditEntry.of(AuditAction.MAIL_SUBSCRIPTION_UPDATE, AuditTargetType.STORE, storeId)
                .details(AuditDiff.create()
                        .with("operation", "cancel")
                        .with("plan", subscription.getPlanName())
                        .with("endsAt", subscription.getEndsAt().toString())));
        return get();
    }

    private void requireOwnSmtp(String host, Integer port, SmtpSecurity security, String username, String password,
                                String fromEmail) {
        if (host == null || port == null || security == null || fromEmail == null) {
            throw new BusinessException("Para usar tu propio servidor completa servidor, puerto, seguridad y la "
                    + "dirección desde la que se envía.");
        }
        if (username != null && password == null) {
            throw new BusinessException("Falta la contraseña del usuario " + username + ".");
        }
        try {
            Optional<String> violation = guard.violation(host, port, security);
            if (violation.isPresent()) {
                throw new BusinessException(violation.get());
            }
        } catch (UnknownHostException e) {
            throw new BusinessException("No encontramos el servidor " + host + ". Revisa el nombre.");
        }
    }

    private StoreMailDto dto(Long storeId, StoreMailSettings s) {
        Optional<StoreMailSubscription> subscription = mailer.effectiveSubscription(storeId);
        String period = periods.keyOf(Instant.now());
        boolean verified = s.getSenderDomain() != null && s.getSenderDomainVerifiedAt() != null;
        return new StoreMailDto(s.getMode(), s.getSmtpHost(), s.getSmtpPort(), s.getSmtpSecurity(),
                s.getSmtpUsername(), s.getSmtpPassword() != null, s.getFromEmail(), s.getFromName(), s.getReplyTo(),
                s.isSendSaleDocument(), verified ? s.getSenderDomain() : null,
                subscription.map(MailSubscriptionDto::of).orElse(null), period, usage.used(storeId, period),
                planRepository.findByActiveTrueOrderByMonthlyPriceAscIdAsc().stream().map(MailPlanDto::of).toList(),
                policy.platformConfigured(), policy.allowLocalRelay(), freeMail.statusOf(storeId));
    }

    private static String currentAdminEmail() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthPrincipal principal
                && principal.subject() != null) {
            return principal.subject();
        }
        throw new BusinessException("No sabemos a qué correo enviar la prueba.");
    }

    private static String rootMessage(Throwable e) {
        Throwable current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private static String trimmed(String value) {
        if (value == null) {
            return null;
        }
        String t = value.trim();
        return t.isEmpty() ? null : t;
    }

    private record Snapshot(String mode, String host, Integer port, String security, String username,
                            String fromEmail, String fromName, String replyTo, boolean sendSaleDocument,
                            boolean passwordSet) {
        static Snapshot of(StoreMailSettings s) {
            return new Snapshot(s.getMode().name(), s.getSmtpHost(), s.getSmtpPort(),
                    s.getSmtpSecurity() == null ? null : s.getSmtpSecurity().name(), s.getSmtpUsername(),
                    s.getFromEmail(), s.getFromName(), s.getReplyTo(), s.isSendSaleDocument(),
                    s.getSmtpPassword() != null);
        }
    }
}
