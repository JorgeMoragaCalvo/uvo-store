package org.uvo.uvostore.controller.platform;

import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.mail.MailPlanDto;
import org.uvo.uvostore.service.mail.FreeMailService;
import org.uvo.uvostore.service.mail.PlatformMailService;

import java.math.BigDecimal;
import java.util.List;

/**
 * V56. El servicio de correo de la plataforma: los planes (precio y cuota mensual, configurables), lo contratado por
 * las tiendas para cobrarlo, y el dominio con que firma por cada tienda, que fija el panel de dominios.
 *
 * <p>V65. También el correo gratuito: ROOT lo enciende y apaga desde FrontPOS, y AlfozAPI llama a estas rutas.
 */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Correo (plataforma)", description = "Planes del servicio de correo, suscripciones para cobrar y dominio de envío por tienda; header X-Platform-Key, solo desde la red privada")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "platformApiKey")
@RestController
@RequestMapping("/api/platform")
public class PlatformMailController {

    private final PlatformMailService service;
    private final FreeMailService freeMail;

    public PlatformMailController(PlatformMailService service, FreeMailService freeMail) {
        this.service = service;
        this.freeMail = freeMail;
    }

    /** V65. La configuración del correo gratuito y, por tienda, lo enviado gratis en el mes {@code period}. */
    @GetMapping("/mail/free-service")
    public FreeMailService.Report freeService(@RequestParam(required = false) String period) {
        return freeMail.report(period);
    }

    /** V65. Lo que no viene, no cambia. Repetir lo mismo no hace nada. */
    @PutMapping("/mail/free-service")
    public FreeMailService.Config updateFreeService(@RequestBody FreeServiceRequest request) {
        return freeMail.update(request.enabled(), request.monthlyLimit());
    }

    /** V65. Saca la tienda del correo gratuito hasta que se la vuelva a incluir. */
    @PutMapping("/stores/{id}/mail-free-exclusion")
    public ResponseEntity<Void> excludeFromFreeMail(@PathVariable Long id,
                                                    @RequestBody(required = false) FreeExclusionRequest request) {
        freeMail.exclude(id, request == null ? null : request.reason());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/stores/{id}/mail-free-exclusion")
    public ResponseEntity<Void> includeInFreeMail(@PathVariable Long id) {
        freeMail.include(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/mail/plans")
    public List<MailPlanDto> plans() {
        return service.plans();
    }

    @PostMapping("/mail/plans")
    public MailPlanDto createPlan(@RequestBody PlanRequest request) {
        return service.createPlan(request.code(), request.name(), request.monthlyQuota(), request.monthlyPrice(),
                request.active());
    }

    /** Vale para lo que se contrate desde ahora; lo ya contratado conserva su precio y su cuota. */
    @PutMapping("/mail/plans/{id}")
    public MailPlanDto updatePlan(@PathVariable Long id, @RequestBody PlanRequest request) {
        return service.updatePlan(id, request.name(), request.monthlyQuota(), request.monthlyPrice(),
                request.active());
    }

    /** Lo contratado que estuvo vigente en el mes {@code period} (AAAA-MM; el actual si falta), con lo enviado. */
    @GetMapping("/mail/subscriptions")
    public List<PlatformMailService.BillingLine> subscriptions(@RequestParam(required = false) String period) {
        return service.billing(period);
    }

    /** Lo llama el panel de dominios cuando el dominio de la tienda ya tiene SPF/DKIM del servicio de la plataforma. */
    @PutMapping("/stores/{id}/mail-sender-domain")
    public ResponseEntity<Void> setSenderDomain(@PathVariable Long id, @RequestBody SenderDomainRequest request) {
        service.setSenderDomain(id, request.domain(), Boolean.TRUE.equals(request.verified()));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/stores/{id}/mail-sender-domain")
    public ResponseEntity<Void> clearSenderDomain(@PathVariable Long id) {
        service.clearSenderDomain(id);
        return ResponseEntity.noContent().build();
    }

    /** {@code code} solo se usa al crear: después no cambia. */
    public record PlanRequest(String code, String name, Integer monthlyQuota, BigDecimal monthlyPrice,
                              Boolean active) {
    }

    public record FreeServiceRequest(Boolean enabled, Integer monthlyLimit) {
    }

    public record FreeExclusionRequest(String reason) {
    }

    public record SenderDomainRequest(@NotNull String domain, Boolean verified) {
    }
}
