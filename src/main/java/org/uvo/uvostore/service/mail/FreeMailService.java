package org.uvo.uvostore.service.mail;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.security.AuthPrincipal;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * V65. El correo gratuito de la plataforma. ROOT lo enciende y lo apaga para todas las tiendas desde FrontPOS
 * (AlfozAPI llama a {@code /api/platform/mail/free-service}). Encendido, una tienda sin servicio propio envía a sus
 * compradores por el SMTP de la plataforma ({@link StoreMailer}) hasta {@code monthly_limit} correos al mes; al llegar,
 * lo que queda de ese mes falla y se ve en «Envíos fallidos». ROOT puede sacar una tienda del servicio hasta que la
 * vuelva a incluir.
 *
 * <p>Lee con SQL plano: son una fila de configuración y una lista de exclusiones, sin entidades que mantener.
 */
@Service
public class FreeMailService {

    /** Un límite que nadie escribe a propósito: más que eso ya no es un servicio de cortesía. */
    static final int MAX_MONTHLY_LIMIT = 1_000_000;
    private static final int MAX_REASON = 200;

    private final NamedParameterJdbcTemplate jdbc;
    private final StoreRepository storeRepository;
    private final StoreMailUsage usage;
    private final MailPeriods periods;
    private final AuditTrail auditTrail;

    public FreeMailService(NamedParameterJdbcTemplate jdbc, StoreRepository storeRepository, StoreMailUsage usage,
                           MailPeriods periods, AuditTrail auditTrail) {
        this.jdbc = jdbc;
        this.storeRepository = storeRepository;
        this.usage = usage;
        this.periods = periods;
        this.auditTrail = auditTrail;
    }

    /** La configuración de toda la plataforma. */
    public record Config(boolean enabled, int monthlyLimit, Instant updatedAt, String updatedBy) {
    }

    /**
     * Lo que ve una tienda en «Correo».
     *
     * @param enabled      ROOT tiene encendido el servicio gratuito
     * @param available    esta tienda puede usarlo: encendido y sin exclusión (si lo usa depende de su modo)
     * @param excluded     ROOT sacó a esta tienda del servicio gratuito
     * @param limitReached ya envió {@code monthlyLimit} correos gratuitos este mes
     */
    public record StoreStatus(boolean enabled, boolean available, boolean excluded, int monthlyLimit,
                              int usedThisMonth, boolean limitReached) {
    }

    /** Una tienda en el informe de ROOT. {@code mode} es el servicio que eligió: NONE usa el gratuito si puede. */
    public record StoreUsage(Long storeId, String slug, String name, String status, String mode, boolean excluded,
                             Instant excludedAt, String excludedBy, String reason, int freeSent, boolean limitReached) {
    }

    public record Report(Config config, String period, List<StoreUsage> stores) {
    }

    @Transactional(readOnly = true)
    public Config config() {
        return jdbc.queryForObject(
                "SELECT enabled, monthly_limit, updated_at, updated_by FROM platform_mail_free_service WHERE id = 1",
                new MapSqlParameterSource(),
                (rs, i) -> new Config(rs.getBoolean("enabled"), rs.getInt("monthly_limit"),
                        instant(rs.getTimestamp("updated_at")), rs.getString("updated_by")));
    }

    public boolean excluded(Long storeId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM store_mail_free_exclusions WHERE store_id = :store)",
                new MapSqlParameterSource("store", storeId), Boolean.class));
    }

    /** El estado para el panel de una tienda. */
    @Transactional(readOnly = true)
    public StoreStatus statusOf(Long storeId) {
        Config config = config();
        boolean excluded = excluded(storeId);
        int used = usage.usedFree(storeId, periods.keyOf(Instant.now()));
        return new StoreStatus(config.enabled(), config.enabled() && !excluded, excluded, config.monthlyLimit(),
                used, used >= config.monthlyLimit());
    }

    /** Enciende, apaga o cambia el límite. Repetir lo mismo no cambia nada ni deja auditoría. */
    @Transactional
    public Config update(Boolean enabled, Integer monthlyLimit) {
        Config before = config();
        boolean newEnabled = enabled != null ? enabled : before.enabled();
        int newLimit = monthlyLimit != null ? monthlyLimit : before.monthlyLimit();
        if (newLimit <= 0 || newLimit > MAX_MONTHLY_LIMIT) {
            throw new BusinessException("El límite mensual tiene que estar entre 1 y " + MAX_MONTHLY_LIMIT + " correos.");
        }
        AuditDiff diff = AuditDiff.create()
                .value("enabled", before.enabled(), newEnabled)
                .value("monthlyLimit", before.monthlyLimit(), newLimit);
        if (!diff.hasChanges()) {
            return before;
        }
        jdbc.update("""
                UPDATE platform_mail_free_service
                SET enabled = :enabled, monthly_limit = :limit, updated_at = now(), updated_by = :by
                WHERE id = 1
                """, new MapSqlParameterSource().addValue("enabled", newEnabled).addValue("limit", newLimit)
                .addValue("by", operator()));
        auditTrail.record(AuditEntry.of(AuditAction.MAIL_FREE_SERVICE_UPDATE, AuditTargetType.MAIL_FREE_SERVICE, 1L)
                .details(diff));
        return config();
    }

    /** Saca una tienda del servicio gratuito hasta que ROOT la vuelva a incluir. Repetirlo actualiza el motivo. */
    @Transactional
    public void exclude(Long storeId, String reason) {
        store(storeId);
        String clean = reason == null || reason.isBlank() ? null : reason.trim();
        if (clean != null && clean.length() > MAX_REASON) {
            throw new BusinessException("El motivo admite hasta " + MAX_REASON + " caracteres.");
        }
        boolean was = excluded(storeId);
        jdbc.update("""
                INSERT INTO store_mail_free_exclusions (store_id, excluded_at, excluded_by, reason)
                VALUES (:store, now(), :by, :reason)
                ON CONFLICT (store_id) DO UPDATE SET reason = EXCLUDED.reason
                """, new MapSqlParameterSource().addValue("store", storeId).addValue("by", operator())
                .addValue("reason", clean));
        if (!was) {
            auditTrail.record(AuditEntry.of(AuditAction.MAIL_FREE_EXCLUSION_UPDATE, AuditTargetType.STORE, storeId)
                    .forStore(storeId)
                    .details(AuditDiff.create().value("excluded", false, true).opaque("reason", null, clean)));
        }
    }

    /** Vuelve a incluir una tienda. Si no estaba excluida, no hace nada. */
    @Transactional
    public void include(Long storeId) {
        store(storeId);
        int removed = jdbc.update("DELETE FROM store_mail_free_exclusions WHERE store_id = :store",
                new MapSqlParameterSource("store", storeId));
        if (removed > 0) {
            auditTrail.record(AuditEntry.of(AuditAction.MAIL_FREE_EXCLUSION_UPDATE, AuditTargetType.STORE, storeId)
                    .forStore(storeId)
                    .details(AuditDiff.create().value("excluded", true, false)));
        }
    }

    /**
     * Las tiendas no cerradas, con su servicio elegido y lo que enviaron gratis en el mes {@code period} (AAAA-MM; el
     * actual si falta). Primero las que más enviaron.
     */
    @Transactional(readOnly = true)
    public Report report(String period) {
        YearMonth month;
        try {
            month = period == null || period.isBlank() ? periods.monthOf(Instant.now()) : periods.parse(period);
        } catch (DateTimeParseException e) {
            throw new BusinessException("El periodo va como AAAA-MM.");
        }
        Config config = config();
        String key = periods.key(month);
        List<StoreUsage> stores = jdbc.query("""
                SELECT s.id, s.slug, s.name, s.status, COALESCE(m.mode, 'NONE') AS mode,
                       e.store_id IS NOT NULL AS excluded, e.excluded_at, e.excluded_by, e.reason,
                       COALESCE(u.free_sent_count, 0) AS free_sent
                FROM stores s
                LEFT JOIN store_mail_settings m ON m.store_id = s.id
                LEFT JOIN store_mail_free_exclusions e ON e.store_id = s.id
                LEFT JOIN store_mail_usage u ON u.store_id = s.id AND u.period = :period
                WHERE s.status <> 'CLOSED'
                ORDER BY free_sent DESC, s.id
                """, new MapSqlParameterSource("period", key),
                (rs, i) -> new StoreUsage(rs.getLong("id"), rs.getString("slug"), rs.getString("name"),
                        rs.getString("status"), rs.getString("mode"), rs.getBoolean("excluded"),
                        instant(rs.getTimestamp("excluded_at")), rs.getString("excluded_by"), rs.getString("reason"),
                        rs.getInt("free_sent"), rs.getInt("free_sent") >= config.monthlyLimit()));
        return new Report(config, key, stores);
    }

    private Store store(Long storeId) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new NoSuchElementException("Store " + storeId + " not found"));
        if (store.isClosed()) {
            throw new BusinessException("La tienda está cerrada.");
        }
        return store;
    }

    /** Quién lo hizo, para mostrarlo junto a la exclusión: el operador de {@code X-Platform-Operator}, si vino. */
    private static String operator() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthPrincipal principal) {
            String subject = principal.subject();
            return subject == null || subject.length() <= 64 ? subject : subject.substring(0, 64);
        }
        return null;
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
