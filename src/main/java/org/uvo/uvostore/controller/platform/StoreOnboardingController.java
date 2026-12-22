package org.uvo.uvostore.controller.platform;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.platform.StoreOnboardingCommand;
import org.uvo.uvostore.service.platform.StoreOnboardingResponse;
import org.uvo.uvostore.service.platform.StoreOnboardingService;

// Protected by PlatformApiKeyAuthFilter (X-Platform-Key header, and only from the private network
// since POS-6), not by the per-store JWT scheme the rest of /api/admin/** uses — there's no tenant
// yet when a store is being created, and this is only ever called by the operator team or by the
// UvoPOS backend, never by a client.
@io.swagger.v3.oas.annotations.tags.Tag(name = "Alta de tiendas (plataforma)", description = "Creación de tiendas nuevas por el equipo operador o por UvoPOS, header X-Platform-Key, solo desde la red privada")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "platformApiKey")
@RestController
@RequestMapping("/api/platform/stores")
public class StoreOnboardingController {

    private final StoreOnboardingService storeOnboardingService;

    public StoreOnboardingController(StoreOnboardingService storeOnboardingService) {
        this.storeOnboardingService = storeOnboardingService;
    }

    // POS-6: lo llama también el backend de UvoPOS al activar el módulo, con el bloque `pos`. Es idempotente
    // por la empresa del POS: un reintento devuelve la tienda que ya existe, con created=false.
    @io.swagger.v3.oas.annotations.Operation(summary = "Crea una tienda, o conecta al POS una que ya existe",
            description = """
                    Sin el bloque `pos` (el panel de dominios), crea la tienda e invita a su dueño; un nick que ya \
                    existe responde 400 «Ese nick ya está en uso».

                    Con el bloque `pos` (UvoPOS al activar el módulo de tienda web), crea la tienda y su conexión \
                    con el POS en el mismo paso. Es idempotente por `pos.companyId`: un reintento con el mismo nick, \
                    el mismo correo del dueño y las mismas llaves devuelve la tienda con `created=false`, y uno con \
                    otros datos responde 400.

                    **Adopción.** Con el bloque `pos`, un nick existente cuya tienda no tiene conexión con el POS y \
                    cuyo dueño tiene el correo `adminEmail` (sin distinguir mayúsculas) se conecta en vez de \
                    rechazarse, y responde `created=false`. Solo instala la conexión y sus llaves y enciende \
                    `pos_sync_enabled`: no cambia el nombre, el dominio, el dueño ni el catálogo, ni envía \
                    invitación. Responde 400 si la tienda está cerrada, si el correo no es el de su dueño activo, si \
                    ya tiene alguna conexión con el POS o si `domain` no viene vacío ni es el de la tienda. Una \
                    tienda suspendida se conecta y sigue suspendida (`status`).""")
    @PostMapping
    public StoreOnboardingResponse create(@Valid @RequestBody StoreOnboardingRequest request) {
        StoreOnboardingRequest.PosLinkRequest pos = request.pos();
        return storeOnboardingService.createStore(new StoreOnboardingCommand(
                request.slug(), request.domain(), request.storeName(),
                request.adminName(), request.adminEmail(), request.businessType(),
                pos == null ? null : new StoreOnboardingCommand.PosLink(pos.companyId(), pos.companyName(),
                        pos.apiUrl(), pos.outboundKeyId(), pos.outboundSecret(), pos.inboundKeyId(),
                        pos.inboundSecret(), pos.scopes(), pos.contract(), pos.state())
        ));
    }

    @PutMapping("/{id}/domain")
    public StoreOnboardingResponse updateDomain(@PathVariable Long id, @Valid @RequestBody UpdateStoreDomainRequest request) {
        return storeOnboardingService.updateDomain(id, request.domain());
    }

    // Quita el dominio propio: la tienda vuelve a responder solo en su subdominio de plataforma y los enlaces que
    // salen vuelven a él. Lo llama el panel de dominios al dar de baja el dominio de un cliente; sin esto el
    // dominio quedaba en la tienda (el PUT exige uno) y ocupado para cualquier otra. Quitarlo dos veces no hace nada.
    @DeleteMapping("/{id}/domain")
    public StoreOnboardingResponse clearDomain(@PathVariable Long id) {
        return storeOnboardingService.clearDomain(id);
    }

    // PROD-04. El dominio propio de una tienda no se usa en los enlaces que salen hasta que alguien
    // comprueba que apunta aquí; esto registra esa comprobación. Es operación de plataforma, igual que el
    // alta, y por eso vive detrás de X-Platform-Key y no del panel del cliente: el cliente no controla
    // su propio DNS desde aquí.
    @PutMapping("/{id}/domain/verified")
    public StoreOnboardingResponse setDomainVerified(@PathVariable Long id,
                                                      @Valid @RequestBody SetDomainVerifiedRequest request) {
        return storeOnboardingService.setDomainVerified(id, request.verified());
    }
}
