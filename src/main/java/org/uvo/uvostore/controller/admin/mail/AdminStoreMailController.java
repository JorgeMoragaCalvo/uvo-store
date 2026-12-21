package org.uvo.uvostore.controller.admin.mail;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.mail.StoreMailCommand;
import org.uvo.uvostore.service.mail.StoreMailDto;
import org.uvo.uvostore.service.mail.StoreMailService;

/** V56. «Correo» en el panel: el servicio con que la tienda escribe a sus compradores y el plan de la plataforma. */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Correo de la tienda (admin)", description = "Servicio de correo de la tienda: SMTP propio o plan de la plataforma, JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/mail")
public class AdminStoreMailController {

    private final StoreMailService service;

    public AdminStoreMailController(StoreMailService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('settings.view')")
    public StoreMailDto show() {
        return service.get();
    }

    @PutMapping
    @PreAuthorize("hasAuthority('settings.manage')")
    public StoreMailDto update(@Valid @RequestBody StoreMailCommand command) {
        return service.update(command);
    }

    /** Un correo de prueba al administrador que lo pide, con la configuración guardada. */
    @PostMapping("/test")
    @PreAuthorize("hasAuthority('settings.manage')")
    public StoreMailService.TestResult test() {
        return service.test();
    }

    @PostMapping("/subscription")
    @PreAuthorize("hasAuthority('settings.manage')")
    public StoreMailDto contract(@Valid @RequestBody ContractRequest request) {
        return service.contract(request.planId());
    }

    /** Cancela al final del mes; hasta entonces el servicio sigue enviando. */
    @DeleteMapping("/subscription")
    @PreAuthorize("hasAuthority('settings.manage')")
    public StoreMailDto cancel() {
        return service.cancel();
    }

    public record ContractRequest(@NotNull Long planId) {
    }
}
