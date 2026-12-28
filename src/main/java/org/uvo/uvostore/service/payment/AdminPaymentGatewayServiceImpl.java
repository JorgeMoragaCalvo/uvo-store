package org.uvo.uvostore.service.payment;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.audit.enums.AuditAction;
import org.uvo.uvostore.entity.audit.enums.AuditTargetType;
import org.uvo.uvostore.entity.payment.PaymentGatewayConfig;
import org.uvo.uvostore.entity.payment.enums.PaymentGatewayType;
import org.uvo.uvostore.repository.PaymentGatewayConfigRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.audit.AuditDiff;
import org.uvo.uvostore.service.audit.AuditEntry;
import org.uvo.uvostore.service.audit.AuditTrail;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class AdminPaymentGatewayServiceImpl implements AdminPaymentGatewayService {

    private final PaymentGatewayConfigRepository repository;
    private final AuditTrail auditTrail;
    private final PaymentPlatformPolicy gatewayPolicy;

    public AdminPaymentGatewayServiceImpl(PaymentGatewayConfigRepository repository, AuditTrail auditTrail,
                                          PaymentPlatformPolicy gatewayPolicy) {
        this.repository = repository;
        this.auditTrail = auditTrail;
        this.gatewayPolicy = gatewayPolicy;
    }

    @Override
    @Transactional(readOnly = true)
    public List<PaymentGatewayConfigDto> list() {
        return repository.findByStoreId(TenantContext.requireStoreId()).stream().map(this::toDto).toList();
    }

    @Override
    public List<PaymentGatewayAvailabilityDto> availability() {
        return Arrays.stream(PaymentGatewayType.values())
                .map(gateway -> gatewayPolicy.isEnabled(gateway)
                        ? new PaymentGatewayAvailabilityDto(gateway.name(), true, null)
                        : new PaymentGatewayAvailabilityDto(gateway.name(), false,
                                PaymentPlatformPolicy.unavailableReason(gateway)))
                .toList();
    }

    @Override
    @Transactional
    public PaymentGatewayConfigDto upsert(PaymentGatewayType gateway, PaymentGatewayConfigCommand command) {
        // IMP-02 / IMP-07. Una pasarela apagada en la plataforma no se puede activar. Sí se puede guardar desactivada:
        // es lo que hace una tienda que la tenía activada de antes para dejar de verla como activa en el panel.
        if (command.enabled()) {
            gatewayPolicy.requireEnabled(gateway);
        }
        Long storeId = TenantContext.requireStoreId();
        PaymentGatewayConfig config = repository.findByStoreIdAndGateway(storeId, gateway).orElseGet(() -> {
            PaymentGatewayConfig created = new PaymentGatewayConfig();
            created.setStore(TenantContext.requireCurrent());
            created.setGateway(gateway);
            return created;
        });
        // PROD-18. Lo de antes, en claro y en memoria (el conversor ya lo descifró al cargar).
        boolean created = config.getId() == null;
        boolean wasEnabled = config.isEnabled();
        Map<String, String> previousCredentials = new HashMap<>(config.getCredentials());
        config.setEnabled(command.enabled());
        if (command.credentials() != null) {
            Map<String, String> merged = new HashMap<>(config.getCredentials());
            merged.putAll(command.credentials());
            config.setCredentials(merged);
        }
        // M3: MercadoPago's webhook signature can only be verified with a per-merchant secret, so
        // enabling the gateway without one would mean either an unverifiable webhook or a silent
        // failure in production. Refused here, at the point of configuration, where the person can
        // actually do something about it.
        if (gateway == PaymentGatewayType.MERCADOPAGO && config.isEnabled()) {
            String webhookSecret = config.getCredentials().get("webhookSecret");
            if (webhookSecret == null || webhookSecret.isBlank()) {
                throw new IllegalArgumentException(
                        "Para activar MercadoPago debes configurar el secreto de webhook "
                                + "(Tus integraciones > Webhooks en el panel de MercadoPago).");
            }
        }
        // Lo mismo con el código de comercio hijo de Webpay: sin él la tienda ofrecía Webpay en el checkout, y el
        // comprador armaba el pedido para recibir «Falta configurar el código de comercio» recién al pagar.
        if (gateway == PaymentGatewayType.WEBPAY && config.isEnabled()) {
            String childCommerceCode = config.getCredentials().get("childCommerceCode");
            if (childCommerceCode == null || childCommerceCode.isBlank()) {
                throw new IllegalArgumentException(
                        "Para activar Webpay escribe el código de comercio hijo que Transbank asignó a tu tienda "
                                + "bajo el Mall de la plataforma.");
            }
        }

        PaymentGatewayConfig saved = repository.save(config);
        // De las credenciales, solo qué clave se puso, se reemplazó o se borró: ningún valor, tampoco las públicas.
        AuditDiff diff = AuditDiff.create()
                .value("enabled", wasEnabled, saved.isEnabled())
                .credentials("credentials", previousCredentials, saved.getCredentials());
        if (created || diff.hasChanges()) {
            auditTrail.record(AuditEntry.of(AuditAction.PAYMENT_GATEWAY_UPDATE, AuditTargetType.PAYMENT_GATEWAY_CONFIG,
                            saved.getId())
                    .details(diff.with("gateway", gateway).with("created", created)));
        }
        return toDto(saved);
    }

    private PaymentGatewayConfigDto toDto(PaymentGatewayConfig config) {
        Map<String, Boolean> credentialsSet = new HashMap<>();
        config.getCredentials().forEach((key, value) -> credentialsSet.put(key, value != null && !value.isBlank()));
        return new PaymentGatewayConfigDto(config.getId(), config.getGateway().name(), config.isEnabled(), credentialsSet);
    }
}
