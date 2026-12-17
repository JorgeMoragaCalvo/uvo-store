package org.uvo.uvostore.entity.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.uvo.uvostore.entity.tenant.enums.BusinessType;
import org.uvo.uvostore.entity.tenant.enums.StoreStatus;

// The tenant root — every other tenant-scoped table carries a store_id FK to this table
// (Fase 0 of the multi-tenant retrofit, see docs/plan). slug doubles as the subdomain used by
// TenantResolutionFilter to identify which store a storefront request belongs to; domain is the
// client's own custom domain (optional — resolved ahead of slug when present, see
// TenantResolutionFilter). slug-based access keeps working regardless, as an internal fallback.
@Entity
@Table(name = "stores")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Store {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true)
    private String slug;

    @Column(unique = true)
    private String domain;

    // PROD-04. Cuándo se comprobó que `domain` apunta de verdad aquí (DNS y TLS). NULL = sin verificar.
    // Solo gobierna la construcción de enlaces de salida (StorePublicUrlResolver), nunca la resolución de
    // entrada: StoreHostResolver acepta el dominio igual, porque si no no habría forma de comprobarlo
    // antes de marcarlo. Cambiar el dominio lo vuelve a poner en NULL (StoreOnboardingServiceImpl).
    @Column(name = "domain_verified_at")
    private Instant domainVerifiedAt;

    @Column(name = "owner_user_id")
    private Long ownerUserId;

    // G5: era un String libre ("active"), sin restricción en la base y sin ningún lector. Ahora es
    // el interruptor que TenantResolutionFilter consulta en cada petición, respaldado por el CHECK
    // de V18.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private StoreStatus status = StoreStatus.ACTIVE;

    // PROD-23. Cuándo cambió el estado por última vez (V29). NULL = nunca, desde el alta.
    @Column(name = "status_changed_at")
    private Instant statusChangedAt;

    // V43, Etapa 4 por rubro. Lo elige el alta y lo cambia el comerciante en «Config. de tienda»; solo decide qué se le
    // sugiere (BusinessTemplateService).
    @Enumerated(EnumType.STRING)
    @Column(name = "business_type", nullable = false, length = 30)
    @Builder.Default
    private BusinessType businessType = BusinessType.OTHER;

    public boolean isActive() {
        return status == StoreStatus.ACTIVE;
    }

    public boolean isSuspended() {
        return status == StoreStatus.SUSPENDED;
    }

    public boolean isClosed() {
        return status == StoreStatus.CLOSED;
    }

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;
}
