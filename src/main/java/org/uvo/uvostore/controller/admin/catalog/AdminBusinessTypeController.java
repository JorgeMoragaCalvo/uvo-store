package org.uvo.uvostore.controller.admin.catalog;

import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.catalog.BusinessTemplateService;
import org.uvo.uvostore.service.catalog.BusinessTypeDto;

/**
 * Etapa 4 por rubro. Las tres llamadas responden lo mismo: el rubro y lo que falta por agregar. El rubro es un ajuste de
 * la tienda; agregar lo sugerido crea atributos y filtros, así que pide el permiso del catálogo.
 */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Rubro de la tienda (admin)", description = "Rubro y sugerencias de su plantilla, JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/business-type")
public class AdminBusinessTypeController {

    private final BusinessTemplateService businessTemplateService;

    public AdminBusinessTypeController(BusinessTemplateService businessTemplateService) {
        this.businessTemplateService = businessTemplateService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('settings.view')")
    public BusinessTypeDto show() {
        return businessTemplateService.current();
    }

    @PutMapping
    @PreAuthorize("hasAuthority('settings.manage')")
    public BusinessTypeDto update(@Valid @RequestBody BusinessTypeRequest request) {
        return businessTemplateService.changeType(request.businessType());
    }

    @PostMapping("/suggestions")
    @PreAuthorize("hasAuthority('products.manage')")
    public BusinessTypeDto addSuggestions() {
        return businessTemplateService.addSuggestions();
    }
}
