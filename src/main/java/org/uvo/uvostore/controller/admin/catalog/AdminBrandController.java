package org.uvo.uvostore.controller.admin.catalog;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.catalog.BrandDto;
import org.uvo.uvostore.service.catalog.BrandService;

import java.util.List;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Marcas (admin)", description = "CRUD de marcas, JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/brands")
public class AdminBrandController {

    private final BrandService brandService;

    public AdminBrandController(BrandService brandService) {
        this.brandService = brandService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('products.view')")
    public List<BrandDto> index() {
        return brandService.listAll();
    }

    @PostMapping
    @PreAuthorize("hasAuthority('products.manage')")
    public BrandDto create(@RequestBody BrandRequest request) {
        return brandService.createBrand(request.name());
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('products.manage')")
    public BrandDto update(@PathVariable Long id, @RequestBody BrandRequest request) {
        return brandService.renameBrand(id, request.name());
    }

    // Una marca en uso no se elimina: 400 con cuántos productos la usan.
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('products.manage')")
    public void delete(@PathVariable Long id) {
        brandService.deleteBrand(id);
    }
}
