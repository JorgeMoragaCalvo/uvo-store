package org.uvo.uvostore.controller.platform;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.entity.pos.PosConnectionKey;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.service.platform.PosLinkPlatformService;
import org.uvo.uvostore.service.platform.StoreEntitlementService;
import org.uvo.uvostore.service.platform.PosLinkPlatformService.PosKeyResponse;
import org.uvo.uvostore.service.platform.PosLinkPlatformService.PosLinkStateResponse;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Contrato v2 §3.3. Lo que AlfozAPI decide sobre la conexión de una tienda y le entrega aquí: el estado, la llave nueva
 * de una rotación y la revocación de una llave. Mismo acceso que el alta ({@code PlatformApiKeyAuthFilter}: red privada,
 * {@code X-Platform-Key} y {@code X-Platform-Operator} opcional para la auditoría).
 *
 * <p>Los cuerpos van en snake_case, como los ejemplos del contrato. Las respuestas nunca llevan un secreto.
 */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Conexión con UvoPOS (plataforma)", description = "Estado, rotación y revocación de llaves de la conexión de una tienda (contrato v2 §3.3); header X-Platform-Key, solo desde la red privada")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "platformApiKey")
@RestController
@RequestMapping("/api/platform/stores/{id}")
public class PlatformPosLinkController {

    private final PosLinkPlatformService service;
    private final StoreEntitlementService entitlements;
    private final StoreRepository stores;

    public PlatformPosLinkController(PosLinkPlatformService service, StoreEntitlementService entitlements,
                                     StoreRepository stores) {
        this.service = service;
        this.entitlements = entitlements;
        this.stores = stores;
    }

    /**
     * F3, contrato v2 §11: el derecho de uso firmado por AlfozAPI. Uno con {@code seq} igual o menor que el último
     * aplicado responde 200 con {@code applied = false}; uno inválido (firma, tienda, empresa, vencido) es un 400.
     */
    @PutMapping("/entitlement")
    public EntitlementResponse entitlement(@PathVariable Long id, @Valid @RequestBody EntitlementRequest request) {
        if (!stores.existsById(id)) {
            throw new NoSuchElementException("Store " + id + " not found");
        }
        StoreEntitlementService.Result r = entitlements.apply(id, request.token(),
                StoreEntitlementService.Source.PUSH);
        return new EntitlementResponse(r.applied(), r.state() == null ? null : r.state().name(), r.seq(), r.reason());
    }

    public record EntitlementRequest(@NotBlank(message = "Falta el token") @Size(max = 4096) String token) {
    }

    public record EntitlementResponse(boolean applied, String state, long seq, String reason) {
    }

    /** Un {@code seq} igual o menor que el último aplicado responde 200 con {@code applied = false}. */
    @PutMapping("/pos-connection")
    public PosLinkStateResponse updateConnection(@PathVariable Long id, @Valid @RequestBody UpdateConnectionRequest request) {
        return service.updateConnection(id, new PosLinkPlatformService.UpdateCommand(request.seq(), request.state(),
                request.contract(), request.scopes(),
                request.changedAt() == null ? null : request.changedAt().toInstant()));
    }

    @PostMapping("/pos-keys")
    public PosKeyResponse installKey(@PathVariable Long id, @Valid @RequestBody InstallKeyRequest request) {
        return service.installKey(id, new PosLinkPlatformService.InstallKeyCommand(request.direction(),
                request.keyId(), request.secret(), request.previousKeyId(),
                request.previousExpiresAt() == null ? null : request.previousExpiresAt().toInstant()));
    }

    @PostMapping("/pos-keys/{keyId}/revoke")
    public PosKeyResponse revokeKey(@PathVariable Long id, @PathVariable String keyId) {
        return service.revokeKey(id, keyId);
    }

    public record UpdateConnectionRequest(
            @NotNull(message = "Falta el seq") @Positive(message = "El seq debe ser positivo") Long seq,
            @NotNull(message = "Falta el estado") PosLinkState state,
            Integer contract,
            @Size(max = 30, message = "Demasiados permisos") List<String> scopes,
            @JsonProperty("changed_at") OffsetDateTime changedAt) {
    }

    /** Los mensajes de validación no repiten el secreto: vuelven en la respuesta. */
    public record InstallKeyRequest(
            @NotNull(message = "Falta la dirección (OUTBOUND o INBOUND)") PosConnectionKey.Direction direction,
            @JsonProperty("key_id") @NotBlank(message = "Falta el key_id") String keyId,
            @NotBlank(message = "Falta el secreto") String secret,
            @JsonProperty("previous_key_id") String previousKeyId,
            @JsonProperty("previous_expires_at") OffsetDateTime previousExpiresAt) {

        @Override
        public String toString() {
            return "InstallKeyRequest[direction=" + direction + ", keyId=" + keyId + ", previousKeyId=" + previousKeyId
                    + ", secret=***]";
        }
    }
}
