package org.uvo.uvostore.service.catalog;

import java.util.List;

public interface CategoryQueryService {
    List<CategoryDto> rootCategories();
    CategoryDto getBySlug(String slug);

    // Admin reads — every category regardless of active flag. V40: las vigentes, o solo las descontinuadas.
    List<CategoryDto> listAll(boolean discontinued);
    CategoryDto getById(Long id);
}
