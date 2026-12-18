package org.uvo.uvostore.controller.admin.shipping;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.shipping.DeliveryClosedDateDto;
import org.uvo.uvostore.service.shipping.DeliveryClosedDateService;

import java.time.LocalDate;
import java.util.List;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Días sin entregas (admin)",
        description = "Feriados y vacaciones de la tienda: el checkout no los ofrece como día de entrega o de retiro. JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/shipping/closed-dates")
public class AdminDeliveryClosedDateController {

    public record ClosedDateRequest(@NotNull LocalDate date) {
    }

    private final DeliveryClosedDateService service;

    public AdminDeliveryClosedDateController(DeliveryClosedDateService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('shipping.view')")
    public List<DeliveryClosedDateDto> index() {
        return service.upcoming();
    }

    @PostMapping
    @PreAuthorize("hasAuthority('shipping.manage')")
    public DeliveryClosedDateDto create(@Valid @RequestBody ClosedDateRequest request) {
        return service.add(request.date());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('shipping.manage')")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.remove(id);
        return ResponseEntity.noContent().build();
    }
}
