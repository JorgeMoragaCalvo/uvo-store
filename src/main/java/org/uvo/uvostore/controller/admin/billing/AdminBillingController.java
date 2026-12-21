package org.uvo.uvostore.controller.admin.billing;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.tenant.enums.BillingState;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.platform.StoreEntitlementService;

import java.time.Instant;
import java.time.LocalDate;

/**
 * F3: lo que el panel muestra de la suscripción de la tienda (contrato v2 §11). Cualquier administrador lo ve, sin un
 * permiso propio: es justamente lo que tiene que leer quien llega a un panel restringido o suspendido. Pasa siempre
 * por {@code TenantResolutionFilter}, en cualquier estado. El pago no se hace aquí: la suscripción se paga en UvoPOS.
 */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Suscripción de la tienda (admin)", description = "Derecho de uso de la tienda según la suscripción en UvoPOS, JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/billing")
public class AdminBillingController {

    private final StoreRepository stores;

    public AdminBillingController(StoreRepository stores) {
        this.stores = stores;
    }

    /**
     * @param state el estado que rige ({@code ACTIVA} si la tienda nunca recibió un derecho)
     * @param managed la tienda recibe su derecho de AlfozAPI; sin eso los demás campos van vacíos
     * @param stale el último derecho lleva más de 72 h vencido: la tienda queda restringida por la falla, no por el
     *              cobro
     */
    public record BillingDto(String state, boolean managed, boolean stale, Instant since, Instant restrictAt,
                             Instant suspendAt, Instant retentionUntil, LocalDate graceUntil, Instant checkedAt) {
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public BillingDto billing() {
        Store store = stores.findById(TenantContext.requireCurrent().getId()).orElseThrow();
        Instant now = Instant.now();
        BillingState effective = StoreEntitlementService.effective(store, now);
        return new BillingDto(effective.name(), store.getBillingState() != null,
                StoreEntitlementService.stale(store, now), store.getBillingSince(), store.getBillingRestrictAt(),
                store.getBillingSuspendAt(), store.getBillingRetentionUntil(), store.getBillingGraceUntil(),
                store.getBillingCheckedAt());
    }
}
