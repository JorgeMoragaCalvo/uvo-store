package org.uvo.uvostore.entity.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.outbox.enums.OutboxChannel;
import org.uvo.uvostore.entity.outbox.enums.OutboxStatus;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.entity.tenant.Store;

/**
 * PROD-13b. Un efecto posterior al commit de una orden, escrito en la misma transacción que lo origina.
 * Ver {@code V25__outbox.sql} para el porqué y {@code OutboxDispatcher} para cómo se entrega.
 *
 * <p>IMP-06 (V36). También los correos de acceso del panel, que no cuelgan de una orden sino de un usuario: una fila es
 * de una orden ({@link #order}) <b>o</b> de un usuario ({@link #user} + {@link #tokenHash}), según su tipo, y todas
 * llevan su tienda ({@link #store}).
 *
 * <p>Los cambios de estado no pasan por esta entidad sino por los UPDATE condicionados de
 * {@code OutboxMessageRepository}: el estado leído puede estar viejo, y lo que decide es la fila.
 */
@Entity
@Table(name = "outbox_messages")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class OutboxMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    /** Null en los correos de acceso. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id")
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Order order;

    /** IMP-06. La tienda de la fila: la de su orden o la de su usuario. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Store store;

    /** IMP-06. Solo en los correos de acceso: a quién va. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    @OnDelete(action = OnDeleteAction.CASCADE)
    private User user;

    /**
     * IMP-06. Solo en los correos de acceso: el SHA-256 del token que se emitió con la fila, nunca el token. Al
     * entregar se compara con el token vigente del usuario, y si cambió la fila se omite.
     */
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OutboxType type;

    @Column(name = "company_id")
    private Long companyId;

    @Column(name = "dedup_key", nullable = false, unique = true)
    private String dedupKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private OutboxStatus status = OutboxStatus.PENDING;

    @Column(nullable = false)
    @Builder.Default
    private int attempts = 0;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    /**
     * PROD-15b. El id de la petición (o de la pasada de job) que encoló la fila. Se pone en el MDC al entregarla y
     * {@code PosClient} lo manda al POS como {@code X-Request-Id}. Null en las filas anteriores a V30.
     */
    @Column(name = "request_id", length = 64)
    private String requestId;

    /**
     * GAP-04. Cuándo un operador la devolvió a la cola desde el panel por última vez. El plazo de abandono del
     * despachador se mide desde aquí, para que una fila vieja reencolada tenga sus intentos. Null si nunca.
     */
    @Column(name = "requeued_at")
    private Instant requeuedAt;

    /**
     * IMP-08. Solo {@code POS_ORDER}: el cuerpo JSON exacto de la venta, fijado la primera vez que se prepara. Cada
     * reintento manda estos mismos bytes con una firma y un nonce nuevos: con otro cuerpo, la misma clave daría
     * {@code IDEMPOTENCY_CONFLICT} (contrato §8). Null hasta el primer intento.
     */
    @Column(name = "payload", columnDefinition = "TEXT")
    private String payload;

    /** IMP-08. El {@code sale_id} con que el POS registró la venta. Null hasta que se entrega. */
    @Column(name = "pos_sale_id")
    private Long posSaleId;

    /**
     * F6 (V64). El código con que el POS rechazó esta venta ({@code OUT_OF_STOCK}, {@code VALIDATION}…), o
     * {@link #NO_REJECTION_CODE}. Null si no fue rechazada. Se borra al reintentarla desde el panel.
     */
    @Column(name = "pos_rejection_code", length = 64)
    private String posRejectionCode;

    /** F6. Una venta rechazada sin código del POS, o antes de salir. */
    public static final String NO_REJECTION_CODE = "SIN_CODIGO";

    /** F6. El POS tiene algo con esa clave: no se puede tratar como una venta que no registró. */
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";

    /**
     * F6. Una venta que el POS rechazó y que no tiene ni va a tener solo: fallida con un código de rechazo que no es
     * {@code IDEMPOTENCY_CONFLICT}. No congela el stock del producto y no tiene nada que revertir. Si una persona la
     * reintenta vuelve a {@code PENDING} y deja de serlo.
     */
    public boolean isRejectedByPos() {
        return status == OutboxStatus.FAILED && posRejectionCode != null
                && !IDEMPOTENCY_CONFLICT.equals(posRejectionCode);
    }

    /** IMP-06. Un correo de acceso: cuelga de un usuario, no de una orden. */
    public boolean isAccess() {
        return type.channel() == OutboxChannel.ACCESS;
    }

    /** GAP-04. Desde cuándo cuenta el plazo de abandono: el último reencolado manual o, si no hubo, la creación. */
    public Instant retryWindowStart() {
        return requeuedAt != null ? requeuedAt : createdAt;
    }
}
