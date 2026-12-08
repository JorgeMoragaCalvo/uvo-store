package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.service.BusinessException;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.repository.CategoryRepository;
import org.uvo.uvostore.security.TenantContext;

import java.util.HashSet;
import java.util.NoSuchElementException;
import java.util.Set;

@Service
public class CategoryServiceImpl implements CategoryService{

    private final CategoryRepository categoryRepository;
    private final FileStorageService fileStorageService;

    public CategoryServiceImpl(CategoryRepository categoryRepository, FileStorageService fileStorageService) {
        this.categoryRepository = categoryRepository;
        this.fileStorageService = fileStorageService;
    }

    @Override
    @Transactional
    public Category createCategory(CategoryCommand command) {
        Category category = new Category();
        category.setStore(TenantContext.requireCurrent());
        applyCommonFields(category, command);
        if (command.image() != null && !command.image().isEmpty()) {
            category.setImage(fileStorageService.store(command.image(), "categories"));
        }
        return categoryRepository.save(category);
    }

    @Override
    @Transactional
    public Category updateCategory(Long id, CategoryCommand command) {
        Category category = categoryRepository.findById(id)
            .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
            .orElseThrow(() -> new NoSuchElementException("Category " + id + " not found"));
        applyCommonFields(category, command);
        if (command.image() != null && !command.image().isEmpty()) {
            if (category.getImage() != null) {
                fileStorageService.delete(category.getImage());
            }
            category.setImage(fileStorageService.store(command.image(), "categories"));
        }
        return categoryRepository.save(category);
    }

    @Override
    @Transactional
    public void removeImage(Long id) {
        Category category = categoryRepository.findById(id)
            .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
            .orElseThrow(() -> new NoSuchElementException("Category " + id + " not found"));
        if (category.getImage() != null) {
            fileStorageService.delete(category.getImage());
            category.setImage(null);
            categoryRepository.save(category);
        }
    }

    @Override
    @Transactional
    public void deleteCategory(Long id) {
        Category category = categoryRepository.findById(id)
                        .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
                        .orElseThrow(() -> new NoSuchElementException("Category " + id + " not found"));

        if (!category.getChildren().isEmpty()) {
            throw new BusinessException("Cannot delete category with subcategories.");
        }
        if (!category.getProducts().isEmpty()) {
            throw new BusinessException("Cannot delete category with products.");
        }
        if (category.getImage() != null) {
            fileStorageService.delete(category.getImage());
        }
        categoryRepository.deleteById(id);
    }

    private void applyCommonFields(Category category, CategoryCommand command) {
        // El padre se resuelve y valida antes de tocar los demás campos: si se rechaza, la categoría queda igual.
        Category parent = null;
        if (command.parentId() != null) {
            parent = categoryRepository.findById(command.parentId())
                .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Category " + command.parentId() + " not found"));
            rejectCycle(category, parent);
        }
        category.setName(command.name());
        category.setSlug(ProductServiceImpl.slugify(command.name()));
        category.setDescription(command.description());
        category.setActive(command.active());
        category.setSortOrder(command.sortOrder());
        category.setFeatured(command.isFeatured());
        category.setIcon(command.icon());
        category.setParent(parent);
    }

    /**
     * Una categoría no puede quedar dentro de sí misma ni de una de sus subcategorías: con un ciclo, ninguna de
     * las dos es principal y desaparecen de los menús de la tienda. Una categoría nueva (sin id) no tiene hijas.
     * `visited` corta un ciclo que ya exista en los datos entre otras categorías.
     */
    private static void rejectCycle(Category category, Category parent) {
        if (category.getId() == null) {
            return;
        }
        Set<Long> visited = new HashSet<>();
        for (Category ancestor = parent; ancestor != null && visited.add(ancestor.getId()); ancestor = ancestor.getParent()) {
            if (ancestor.getId().equals(category.getId())) {
                throw new BusinessException("Una categoría no puede quedar dentro de sí misma ni de una de sus subcategorías.");
            }
        }
    }
}
