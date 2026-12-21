package org.uvo.uvostore.controller.admin.catalog;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.uvo.uvostore.service.catalog.CategoryCommand;
import org.uvo.uvostore.service.catalog.CategoryDto;
import org.uvo.uvostore.service.catalog.CategoryQueryService;
import org.uvo.uvostore.service.catalog.CategoryService;
import org.uvo.uvostore.service.catalog.DeletionResultDto;

import java.util.List;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Categorías (admin)", description = "CRUD de categorías, JWT bearer con rol ADMIN")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/admin/categories")
public class AdminCategoryController {

    private final CategoryService categoryService;
    private final CategoryQueryService categoryQueryService;
    private final org.uvo.uvostore.service.pos.PosCatalogCommandService posCatalogCommands;
    private final org.uvo.uvostore.service.pos.PosCatalogCommandSender posCatalogCommandSender;

    /**
     * F4 (S4). El vínculo de una categoría con UvoPOS: si ya tiene par, si esta persona puede crearla allí, y el alta
     * pendiente o rechazada.
     */
    public record PosCategoryLinkDto(boolean linked, boolean canPublish, String kind, String status, String error) {
    }

    public AdminCategoryController(CategoryService categoryService, CategoryQueryService categoryQueryService,
                                   org.uvo.uvostore.service.pos.PosCatalogCommandService posCatalogCommands,
                                   org.uvo.uvostore.service.pos.PosCatalogCommandSender posCatalogCommandSender) {
        this.posCatalogCommands = posCatalogCommands;
        this.posCatalogCommandSender = posCatalogCommandSender;
        this.categoryService = categoryService;
        this.categoryQueryService = categoryQueryService;
    }

    // V40. Sin el parámetro, las vigentes; con discontinued=true, solo las descontinuadas.
    @GetMapping
    @PreAuthorize("hasAuthority('categories.view')")
    public List<CategoryDto> index(@RequestParam(defaultValue = "false") boolean discontinued) {
        return categoryQueryService.listAll(discontinued);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('categories.view')")
    public CategoryDto show(@PathVariable Long id) {
        return categoryQueryService.getById(id);
    }

    @PostMapping(consumes = "multipart/form-data")
    @PreAuthorize("hasAuthority('categories.manage')")
    public CategoryDto create(@ModelAttribute CategoryRequest request) {
        var category = categoryService.createCategory(toCommand(request));
        return categoryQueryService.getById(category.getId());
    }

    @PutMapping(value = "/{id}", consumes = "multipart/form-data")
    @PreAuthorize("hasAuthority('categories.manage')")
    public CategoryDto update(@PathVariable Long id, @ModelAttribute CategoryRequest request) {
        var category = categoryService.updateCategory(id, toCommand(request));
        // F4. Un cambio de nombre o visibilidad de una categoría vinculada se intenta mandar a UvoPOS ya.
        posCatalogCommandSender.attemptCategory(id);
        return categoryQueryService.getById(category.getId());
    }

    @DeleteMapping("/{id}/image")
    @PreAuthorize("hasAuthority('categories.manage')")
    public CategoryDto removeImage(@PathVariable Long id) {
        categoryService.removeImage(id);
        return categoryQueryService.getById(id);
    }

    // V44. La guía de tallas propia. Después, la categoría vuelve a usar la de su categoría padre, si tiene.
    @DeleteMapping("/{id}/size-guide")
    @PreAuthorize("hasAuthority('categories.manage')")
    public CategoryDto removeSizeGuide(@PathVariable Long id) {
        categoryService.removeSizeGuide(id);
        return categoryQueryService.getById(id);
    }

    // V40. 200 con lo que pasó, en vez de 204: una categoría con solo productos descontinuados se descontinúa.
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('categories.manage')")
    public DeletionResultDto delete(@PathVariable Long id) {
        DeletionResultDto result = new DeletionResultDto(categoryService.deleteCategory(id));
        posCatalogCommandSender.attemptCategory(id);
        return result;
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize("hasAuthority('categories.manage')")
    public CategoryDto restore(@PathVariable Long id) {
        var category = categoryService.restoreCategory(id);
        return categoryQueryService.getById(category.getId());
    }

    private CategoryCommand toCommand(CategoryRequest r) {
        return new CategoryCommand(r.name(), r.description(), r.parentId(), r.active(), r.sortOrder(), r.isFeatured(), r.icon(), r.image(),
                r.sizeGuideImage(), r.sizeGuideText());
    }

    @GetMapping("/{id}/pos-link")
    @PreAuthorize("hasAuthority('categories.view')")
    public PosCategoryLinkDto posLink(@PathVariable Long id) {
        categoryQueryService.getById(id);
        boolean linked = posCatalogCommands.categoryLinked(id);
        var open = posCatalogCommands.openCategoryCommand(id);
        boolean canPublish = !linked && open.filter(c -> c.getStatus()
                == org.uvo.uvostore.entity.pos.PosCatalogCommand.Status.PENDING).isEmpty()
                && posCatalogCommands.capabilities().createCategories();
        return new PosCategoryLinkDto(linked, canPublish, open.map(c -> c.getKind().name()).orElse(null),
                open.map(c -> c.getStatus().name()).orElse(null),
                open.map(org.uvo.uvostore.entity.pos.PosCatalogCommand::getError).orElse(null));
    }

    /** F4 (S4). Crear en UvoPOS una categoría que solo está en la tienda. */
    @PostMapping("/{id}/pos-publish")
    @PreAuthorize("hasAuthority('categories.manage') and hasAuthority('pos_catalog.manage')")
    public PosCategoryLinkDto publishToPos(@PathVariable Long id) {
        posCatalogCommands.publishCategory(id);
        posCatalogCommandSender.attemptCategory(id);
        return posLink(id);
    }
}
