package org.uvo.uvostore.service.catalog;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.repository.CategoryRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.security.TenantContext;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Service
public class CategoryQueryServiceImpl implements CategoryQueryService {

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final FileStorageService fileStorageService;

    public CategoryQueryServiceImpl(CategoryRepository categoryRepository, ProductRepository productRepository,
                                    FileStorageService fileStorageService) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.fileStorageService = fileStorageService;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CategoryDto> rootCategories() {
        Long storeId = TenantContext.requireStoreId();
        Map<Long, Long> counts = productCounts(storeId, true);
        return categoryRepository.findByStoreIdAndParentIsNullOrderBySortOrderAsc(storeId).stream()
                .filter(Category::isActive)
                .sorted(Comparator.comparingInt(Category::getSortOrder).thenComparing(Category::getName))
                .map(category -> toDto(category, counts))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public CategoryDto getBySlug(String slug) {
        Long storeId = TenantContext.requireStoreId();
        Category category = categoryRepository.findByStoreIdAndSlug(storeId, slug)
                .filter(Category::isActive)
                .orElseThrow(() -> new NoSuchElementException("Category " + slug + " not found"));
        return toDto(category, productCounts(storeId, true));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CategoryDto> listAll(boolean discontinued) {
        Long storeId = TenantContext.requireStoreId();
        Map<Long, Long> counts = productCounts(storeId, false);
        // V40. Esta lista también alimenta los selectores de categoría y de categoría padre: sin las descontinuadas,
        // no se pueden elegir.
        List<Category> categories = discontinued
                ? categoryRepository.findByStoreIdAndDiscontinuedAtIsNotNullOrderByNameAsc(storeId)
                : categoryRepository.findByStoreIdAndDiscontinuedAtIsNullOrderByNameAsc(storeId);
        return categories.stream()
                .map(category -> toDto(category, counts))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public CategoryDto getById(Long id) {
        Long storeId = TenantContext.requireStoreId();
        Category category = categoryRepository.findById(id)
                .filter(c -> c.getStore().getId().equals(storeId))
                .orElseThrow(() -> new NoSuchElementException("Category " + id + " not found"));
        return toDto(category, productCounts(storeId, false));
    }

    /**
     * Productos asignados directamente a cada categoría (una padre no suma los de sus hijas). Se cuenta al
     * leer: el contador guardado (categories.products_count) no lo mantenía nadie y valía siempre 0.
     * El panel cuenta todos; la API pública solo los activos, para no revelar cuántos ocultos hay.
     */
    private Map<Long, Long> productCounts(Long storeId, boolean activeOnly) {
        return productRepository.countByCategory(storeId, activeOnly).stream()
                .collect(Collectors.toMap(ProductRepository.CategoryProductCount::getCategoryId,
                        ProductRepository.CategoryProductCount::getTotal));
    }

    private CategoryDto toDto(Category category, Map<Long, Long> counts) {
        return CategoryDtoMapper.toDto(category, counts.getOrDefault(category.getId(), 0L), fileStorageService);
    }
}
