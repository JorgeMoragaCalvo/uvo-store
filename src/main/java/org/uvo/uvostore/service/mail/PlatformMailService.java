package org.uvo.uvostore.service.mail;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.mail.MailPlan;
import org.uvo.uvostore.entity.mail.StoreMailSettings;
import org.uvo.uvostore.entity.mail.StoreMailSubscription;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.MailPlanRepository;
import org.uvo.uvostore.repository.StoreMailSettingsRepository;
import org.uvo.uvostore.repository.StoreMailSubscriptionRepository;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.regex.Pattern;

/**
 * V56. El lado de la plataforma del servicio de correo: los planes que ofrece (precio y cuota mensual), lo contratado
 * por las tiendas para cobrarlo, y el dominio con que firma por cada tienda, que fija el panel de dominios (Cloudflare
 * for SaaS) cuando el dominio ya tiene SPF/DKIM del servicio.
 */
@Service
public class PlatformMailService {

    private static final Pattern CODE = Pattern.compile("^[a-z0-9][a-z0-9-]{1,39}$");
    private static final Pattern DOMAIN = Pattern.compile(
            "^(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    private final MailPlanRepository planRepository;
    private final StoreMailSubscriptionRepository subscriptionRepository;
    private final StoreMailSettingsRepository settingsRepository;
    private final StoreRepository storeRepository;
    private final StoreMailUsage usage;
    private final MailPeriods periods;
    private final AuditTrail auditTrail;

    public PlatformMailService(MailPlanRepository planRepository,
                               StoreMailSubscriptionRepository subscriptionRepository,
                               StoreMailSettingsRepository settingsRepository, StoreRepository storeRepository,
                               StoreMailUsage usage, MailPeriods periods, AuditTrail auditTrail) {
        this.planRepository = planRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.settingsRepository = settingsRepository;
        this.storeRepository = storeRepository;
        this.usage = usage;
        this.periods = periods;
        this.auditTrail = auditTrail;
    }

    @Transactional(readOnly = true)
    public List<MailPlanDto> plans() {
        return planRepository.findAllByOrderByMonthlyPriceAscIdAsc().stream().map(MailPlanDto::of).toList();
    }

    @Transactional
    public MailPlanDto createPlan(String code, String name, Integer monthlyQuota, BigDecimal monthlyPrice,
                                  Boolean active) {
        String cleanCode = code == null ? null : code.trim().toLowerCase(Locale.ROOT);
        if (cleanCode == null || !CODE.matcher(cleanCode).matches()) {
            throw new BusinessException("El código va en minúsculas, números y guiones (2 a 40 caracteres).");
        }
        if (planRepository.findByCode(cleanCode).isPresent()) {
            throw new BusinessException("Ya existe un plan con el código " + cleanCode + ".");
        }
        MailPlan plan = new MailPlan();
        plan.setCode(cleanCode);
        apply(plan, name, monthlyQuota, monthlyPrice, active == null || active);
        MailPlan saved = planRepository.save(plan);
        auditTrail.record(AuditEntry.of(AuditAction.MAIL_PLAN_UPDATE, AuditTargetType.MAIL_PLAN, saved.getId())
                .details(AuditDiff.create()
                        .with("operation", "create").with("code", saved.getCode())
                        .value("name", null, saved.getName())
                        .value("monthlyQuota", null, saved.getMonthlyQuota())
                        .value("monthlyPrice", null, saved.getMonthlyPrice())
                        .value("active", null, saved.isActive())));
        return MailPlanDto.of(saved);
    }

    /** Cambia el plan para lo que se contrate desde ahora; lo ya contratado conserva su precio y su cuota. */
    @Transactional
    public MailPlanDto updatePlan(Long id, String name, Integer monthlyQuota, BigDecimal monthlyPrice,
                                  Boolean active) {
        MailPlan plan = planRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Plan " + id + " not found"));
        MailPlanDto before = MailPlanDto.of(plan);
        apply(plan, name, monthlyQuota, monthlyPrice, active == null ? plan.isActive() : active);
        MailPlan saved = planRepository.save(plan);
        AuditDiff diff = AuditDiff.create()
                .value("name", before.name(), saved.getName())
                .value("monthlyQuota", before.monthlyQuota(), saved.getMonthlyQuota())
                .value("monthlyPrice", before.monthlyPrice(), saved.getMonthlyPrice())
                .value("active", before.active(), saved.isActive());
        if (diff.hasChanges()) {
            auditTrail.record(AuditEntry.of(AuditAction.MAIL_PLAN_UPDATE, AuditTargetType.MAIL_PLAN, saved.getId())
                    .details(diff.with("operation", "update").with("code", saved.getCode())));
        }
        return MailPlanDto.of(saved);
    }

    /** Para cobrar un mes: lo contratado que estuvo vigente en algún momento de ese mes, con lo enviado en él. */
    @Transactional(readOnly = true)
    public List<BillingLine> billing(String period) {
        YearMonth month;
        try {
            month = period == null ? periods.monthOf(Instant.now()) : periods.parse(period);
        } catch (DateTimeParseException e) {
            throw new BusinessException("El período va como AAAA-MM.");
        }
        String key = periods.key(month);
        List<StoreMailSubscription> overlapping = subscriptionRepository.findOverlapping(periods.start(month),
                periods.start(month.plusMonths(1)));
        return overlapping.stream()
                .map(s -> new BillingLine(MailSubscriptionDto.of(s), key, usage.used(s.getStoreId(), key)))
                .toList();
    }

    public record BillingLine(MailSubscriptionDto subscription, String period, int sentInPeriod) {
    }

    /**
     * El dominio con que firma el servicio de la plataforma por esta tienda. Tiene que ser el dominio propio de la
     * tienda o un subdominio suyo: así el panel de dominios no puede, por error, hacer que una tienda firme como otra.
     * {@code verified = false} lo deja anotado sin usarlo.
     */
    @Transactional
    public void setSenderDomain(Long storeId, String domain, boolean verified) {
        Store store = openStore(storeId);
        String clean = domain == null ? null : domain.trim().toLowerCase(Locale.ROOT);
        if (clean == null || !DOMAIN.matcher(clean).matches()) {
            throw new BusinessException("El dominio no es válido.");
        }
        String own = store.getDomain() == null ? null : store.getDomain().toLowerCase(Locale.ROOT);
        if (own == null || !(clean.equals(own) || clean.endsWith("." + own))) {
            throw new BusinessException("El dominio de envío tiene que ser el dominio de la tienda o un subdominio suyo.");
        }
        StoreMailSettings settings = settingsRepository.findById(storeId)
                .orElseGet(() -> StoreMailSettings.empty(storeId));
        String beforeDomain = settings.getSenderDomain();
        boolean beforeVerified = settings.getSenderDomainVerifiedAt() != null;
        settings.setSenderDomain(clean);
        if (!verified) {
            settings.setSenderDomainVerifiedAt(null);
        } else if (!clean.equals(beforeDomain) || !beforeVerified) {
            settings.setSenderDomainVerifiedAt(Instant.now());
        }
        settingsRepository.save(settings);
        recordDomain(storeId, beforeDomain, beforeVerified, clean, verified);
    }

    @Transactional
    public void clearSenderDomain(Long storeId) {
        openStore(storeId);
        settingsRepository.findById(storeId).ifPresent(settings -> {
            String beforeDomain = settings.getSenderDomain();
            boolean beforeVerified = settings.getSenderDomainVerifiedAt() != null;
            if (beforeDomain == null) {
                return;
            }
            settings.setSenderDomain(null);
            settings.setSenderDomainVerifiedAt(null);
            settingsRepository.save(settings);
            recordDomain(storeId, beforeDomain, beforeVerified, null, false);
        });
    }

    private void recordDomain(Long storeId, String beforeDomain, boolean beforeVerified, String domain,
                              boolean verified) {
        AuditDiff diff = AuditDiff.create()
                .value("senderDomain", beforeDomain, domain)
                .value("verified", beforeVerified, verified);
        if (diff.hasChanges()) {
            auditTrail.record(AuditEntry.of(AuditAction.MAIL_SENDER_DOMAIN_UPDATE, AuditTargetType.STORE, storeId)
                    .forStore(storeId).details(diff));
        }
    }

    private Store openStore(Long storeId) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new NoSuchElementException("Store " + storeId + " not found"));
        if (store.isClosed()) {
            throw new BusinessException("La tienda está cerrada.");
        }
        return store;
    }

    private static void apply(MailPlan plan, String name, Integer monthlyQuota, BigDecimal monthlyPrice,
                              boolean active) {
        String cleanName = name == null ? null : name.trim();
        if (cleanName == null || cleanName.isEmpty() || cleanName.length() > 80) {
            throw new BusinessException("El plan necesita un nombre (hasta 80 caracteres).");
        }
        if (monthlyQuota == null || monthlyQuota <= 0) {
            throw new BusinessException("La cuota mensual tiene que ser mayor que cero.");
        }
        if (monthlyPrice == null || monthlyPrice.signum() < 0 || monthlyPrice.stripTrailingZeros().scale() > 0) {
            throw new BusinessException("El precio mensual va en pesos, sin decimales, y no puede ser negativo.");
        }
        plan.setName(cleanName);
        plan.setMonthlyQuota(monthlyQuota);
        plan.setMonthlyPrice(monthlyPrice);
        plan.setActive(active);
    }
}
