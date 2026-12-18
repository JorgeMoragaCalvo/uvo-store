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

    public AdminCategoryController(CategoryService categoryService, CategoryQueryService categoryQueryService) {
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
        return new DeletionResultDto(categoryService.deleteCategory(id));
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
}
