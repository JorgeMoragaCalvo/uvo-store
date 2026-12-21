package org.uvo.uvostore.service.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.tenant.enums.BillingState;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.service.BusinessException;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * F3, contrato v2 §11: verifica y aplica el derecho de uso que firma AlfozAPI según la suscripción de la empresa.
 *
 * <p>La señal es un JWS Ed25519 que solo AlfozAPI puede firmar; aquí está únicamente la llave pública
 * ({@code POS_ENTITLEMENT_PUBLIC_KEYS}, {@code kid=base64 SPKI}, separadas por coma, para rotar sin cortar). Así nadie
 * reactiva una tienda tocando su propia base o su configuración. Se acepta un token si:</p>
 * <ol>
 *   <li>la firma es válida con la llave de su {@code kid} y el algoritmo es {@code EdDSA};</li>
 *   <li>{@code store_id} es esta tienda y {@code company_id} es la empresa de una de sus conexiones POS activas;</li>
 *   <li>no está vencido ({@code exp});</li>
 *   <li>su {@code seq} es mayor que el último aceptado. Uno igual solo renueva el vencimiento (la consulta cada 15
 *       minutos trae el mismo {@code seq} firmado de nuevo); uno más viejo se ignora.</li>
 * </ol>
 *
 * <p>El estado efectivo ({@link #effective}) es el guardado, salvo que el último token aceptado lleve más de 72 h
 * vencido: entonces es al menos {@code RESTRINGIDA}, nunca {@code SUSPENDIDA} por eso. Una falla de la plataforma no
 * saca de línea una tienda. Un {@code billing_state} nulo (la tienda nunca recibió un derecho) cuenta como
 * {@code ACTIVA}.</p>
 */
@Service
public class StoreEntitlementService {

    private static final Logger log = LoggerFactory.getLogger(StoreEntitlementService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern KID = Pattern.compile("^[A-Za-z0-9._-]{3,40}$");
    private static final Pattern JWS = Pattern.compile("^[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+$");
    /** Más allá del {@code exp} del último derecho aceptado, cuánto se conserva antes de restringir. */
    public static final Duration STALE_AFTER = Duration.ofHours(72);
    static final int MAX_TOKEN_LENGTH = 4096;

    public enum Source { PUSH, PULL }

    public record Result(boolean applied, BillingState state, long seq, String reason) {}

    record Claims(long companyId, long storeId, BillingState state, Instant since, Instant restrictAt,
                  Instant suspendAt, Instant retentionUntil, LocalDate graceUntil, Instant expiresAt, long seq) {}

    private final Map<String, PublicKey> keys;
    private final NamedParameterJdbcTemplate jdbc;
    private final PosConnectionRepository connections;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Autowired
    public StoreEntitlementService(@Value("${app.pos.entitlement.public-keys:}") String publicKeys,
                                   NamedParameterJdbcTemplate jdbc, PosConnectionRepository connections,
                                   AuditTrail auditTrail) {
        this(publicKeys, jdbc, connections, auditTrail, Clock.systemUTC());
    }

    StoreEntitlementService(String publicKeys, NamedParameterJdbcTemplate jdbc, PosConnectionRepository connections,
                            AuditTrail auditTrail, Clock clock) {
        this.keys = parseKeys(publicKeys);
        this.jdbc = jdbc;
        this.connections = connections;
        this.auditTrail = auditTrail;
        this.clock = clock;
    }

    /** {@code kid=base64,kid2=base64}. Un valor mal escrito no arranca: verificaría todo como inválido en silencio. */
    static Map<String, PublicKey> parseKeys(String value) {
        Map<String, PublicKey> out = new LinkedHashMap<>();
        if (value == null || value.isBlank()) {
            return Map.of();
        }
        for (String entry : value.split(",")) {
            String e = entry.trim();
            if (e.isEmpty()) {
                continue;
            }
            int eq = e.indexOf('=');
            String kid = eq < 0 ? "" : e.substring(0, eq).trim();
            if (!KID.matcher(kid).matches()) {
                throw new IllegalStateException("POS_ENTITLEMENT_PUBLIC_KEYS: cada entrada es kid=llave (kid de 3 a 40 "
                        + "caracteres A-Z a-z 0-9 . _ -)");
            }
            try {
                out.put(kid, KeyFactory.getInstance("Ed25519").generatePublic(
                        new X509EncodedKeySpec(Base64.getDecoder().decode(e.substring(eq + 1).trim()))));
            } catch (GeneralSecurityException | IllegalArgumentException ex) {
                throw new IllegalStateException("POS_ENTITLEMENT_PUBLIC_KEYS: la llave de " + kid
                        + " no es una llave pública Ed25519 en base64 (SPKI)");
            }
        }
        return Map.copyOf(out);
    }

    public boolean configured() {
        return !keys.isEmpty();
    }

    // ------------------------------------------------------------------------ estado efectivo

    /** El estado por cobro que rige hoy, con la regla de las 72 h. */
    public static BillingState effective(Store store, Instant now) {
        BillingState base = store.getBillingState() == null ? BillingState.ACTIVA : store.getBillingState();
        return stale(store, now) ? base.atLeast(BillingState.RESTRINGIDA) : base;
    }

    /** El último derecho aceptado lleva más de 72 h vencido sin uno nuevo. */
    public static boolean stale(Store store, Instant now) {
        Instant exp = store.getBillingTokenExpiresAt();
        return exp != null && now.isAfter(exp.plus(STALE_AFTER));
    }

    // ------------------------------------------------------------------------ aplicar

    /**
     * Verifica el token y, si es nuevo, lo guarda. Todo rechazo es un {@link BusinessException} con un mensaje fijo:
     * el token es del POS, no del comprador, pero no hace falta repetir su contenido.
     */
    @Transactional
    public Result apply(long storeId, String token, Source source) {
        if (!configured()) {
            throw new BusinessException("La tienda no tiene configurada la llave pública del derecho de uso "
                    + "(POS_ENTITLEMENT_PUBLIC_KEYS)");
        }
        Claims claims = verify(token);
        if (claims.storeId() != storeId) {
            throw new BusinessException("El derecho de uso es de otra tienda");
        }
        List<PosConnection> active = connections.findActiveByStoreId(storeId);
        if (active.stream().noneMatch(c -> c.getCompanyId() != null && c.getCompanyId() == claims.companyId())) {
            throw new BusinessException("El derecho de uso es de una empresa que no está conectada a esta tienda");
        }
        Instant now = clock.instant();
        if (!claims.expiresAt().isAfter(now)) {
            throw new BusinessException("El derecho de uso está vencido");
        }
        MapSqlParameterSource p = new MapSqlParameterSource("id", storeId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT billing_seq, billing_state FROM stores WHERE id = :id FOR UPDATE", p);
        if (rows.isEmpty()) {
            throw new BusinessException("Tienda no encontrada");
        }
        Long storedSeq = rows.get(0).get("billing_seq") == null ? null
                : ((Number) rows.get(0).get("billing_seq")).longValue();
        String storedState = (String) rows.get(0).get("billing_state");
        p.addValue("exp", Timestamp.from(claims.expiresAt())).addValue("now", Timestamp.from(now));
        if (storedSeq != null && claims.seq() <= storedSeq) {
            if (claims.seq() == storedSeq) {
                // La misma decisión, firmada de nuevo: solo corre el vencimiento.
                jdbc.update("""
                        UPDATE stores SET billing_token_expires_at = GREATEST(billing_token_expires_at, :exp),
                               billing_checked_at = :now WHERE id = :id
                        """, p);
                return new Result(false, BillingState.valueOf(storedState), storedSeq, "already_applied");
            }
            return new Result(false, storedState == null ? null : BillingState.valueOf(storedState), storedSeq, "stale");
        }
        jdbc.update("""
                UPDATE stores
                   SET billing_state = :state, billing_seq = :seq, billing_since = :since,
                       billing_restrict_at = :restrict, billing_suspend_at = :suspend,
                       billing_retention_until = :retention, billing_grace_until = :grace,
                       billing_token_expires_at = :exp, billing_checked_at = :now
                 WHERE id = :id
                """, p.addValue("state", claims.state().name()).addValue("seq", claims.seq())
                .addValue("since", ts(claims.since())).addValue("restrict", ts(claims.restrictAt()))
                .addValue("suspend", ts(claims.suspendAt())).addValue("retention", ts(claims.retentionUntil()))
                .addValue("grace", claims.graceUntil()));
        if (!claims.state().name().equals(storedState)) {
            auditTrail.record(AuditEntry.of(AuditAction.STORE_BILLING_UPDATE, AuditTargetType.STORE, storeId)
                    .forStore(storeId)
                    .details(AuditDiff.create().value("billingState", storedState, claims.state().name())
                            .with("seq", claims.seq()).with("source", source.name())));
            log.info("Tienda {}: derecho de uso {} -> {} (seq {}, {})", storeId, storedState, claims.state(),
                    claims.seq(), source);
        }
        return new Result(true, claims.state(), claims.seq(), null);
    }

    Claims verify(String token) {
        if (token == null || token.length() > MAX_TOKEN_LENGTH || !JWS.matcher(token).matches()) {
            throw new BusinessException("El derecho de uso no es un JWS compacto");
        }
        String[] parts = token.split("\\.");
        try {
            JsonNode header = MAPPER.readTree(Base64.getUrlDecoder().decode(parts[0]));
            if (!"EdDSA".equals(header.path("alg").asText())) {
                throw new BusinessException("El derecho de uso no está firmado con EdDSA");
            }
            PublicKey key = keys.get(header.path("kid").asText());
            if (key == null) {
                throw new BusinessException("El derecho de uso está firmado con una llave desconocida");
            }
            Signature v = Signature.getInstance("Ed25519");
            v.initVerify(key);
            v.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!v.verify(Base64.getUrlDecoder().decode(parts[2]))) {
                throw new BusinessException("La firma del derecho de uso no es válida");
            }
            JsonNode c = MAPPER.readTree(Base64.getUrlDecoder().decode(parts[1]));
            BillingState state = BillingState.valueOf(c.path("state").asText());
            if (!c.path("company_id").canConvertToLong() || !c.path("store_id").canConvertToLong()
                    || !c.path("seq").canConvertToLong() || !c.path("exp").canConvertToLong()) {
                throw new BusinessException("Al derecho de uso le faltan campos");
            }
            return new Claims(c.path("company_id").asLong(), c.path("store_id").asLong(), state,
                    instant(c.path("since")), instant(c.path("restrict_at")), instant(c.path("suspend_at")),
                    instant(c.path("retention_until")),
                    c.path("grace_until").isTextual() ? LocalDate.parse(c.path("grace_until").asText()) : null,
                    Instant.ofEpochSecond(c.path("exp").asLong()), c.path("seq").asLong());
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("El derecho de uso no se pudo leer");
        }
    }

    private static Instant instant(JsonNode node) {
        return node == null || !node.isTextual() ? null : OffsetDateTime.parse(node.asText()).toInstant();
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }
}
