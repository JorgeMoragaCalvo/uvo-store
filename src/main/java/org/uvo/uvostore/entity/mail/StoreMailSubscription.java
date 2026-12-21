package org.uvo.uvostore.entity.mail;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.uvo.uvostore.entity.mail.enums.MailSubscriptionStatus;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * V49. Un plan de correo contratado por una tienda. Precio y cuota se copian al contratar: si el operador cambia el
 * plan después, lo ya contratado no cambia. Cancelada, sigue vigente hasta {@code endsAt}.
 */
@Entity
@Table(name = "store_mail_subscriptions")
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class StoreMailSubscription {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private Long storeId;

    @Column(name = "plan_id", nullable = false, updatable = false)
    private Long planId;

    @Column(name = "plan_name", nullable = false, length = 80)
    private String planName;

    @Column(name = "monthly_quota", nullable = false)
    private int monthlyQuota;

    @Column(name = "monthly_price", nullable = false, precision = 12, scale = 0)
    private BigDecimal monthlyPrice;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MailSubscriptionStatus status;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "ends_at")
    private Instant endsAt;

    /** Vigente en {@code now}: activa, o cancelada pero aún dentro de lo pagado. */
    public boolean isEffectiveAt(Instant now) {
        return status == MailSubscriptionStatus.ACTIVE || (endsAt != null && endsAt.isAfter(now));
    }
}
