package org.uvo.uvostore.controller.admin.catalog;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.catalog.SpecFilterDto;
import org.uvo.uvostore.service.catalog.SpecFilterService;

import java.util.List;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Filtros de la tienda (admin)", description = "Qué características sirven de filtro, JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/spec-filters")
public class AdminSpecFilterController {

    private final SpecFilterService specFilterService;

    public AdminSpecFilterController(SpecFilterService specFilterService) {
        this.specFilterService = specFilterService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('products.view')")
    public List<SpecFilterDto> index() {
        return specFilterService.list();
    }

    // Reemplaza la lista completa: encender, apagar y reordenar son la misma operación.
    @PutMapping
    @PreAuthorize("hasAuthority('products.manage')")
    public List<SpecFilterDto> replace(@RequestBody SpecFiltersRequest request) {
        return specFilterService.replace(request.filters());
    }
}
