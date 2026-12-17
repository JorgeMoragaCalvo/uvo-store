package org.uvo.uvostore.service.catalog;

import java.util.List;

public record CategoryDto(
        Long id,
        String name,
        String slug,
        String description,
        String image,
        Long parentId,
        boolean active,
        int sortOrder,
        CategoryRefDto parent,
        List<CategoryRefDto> children,
        // V44. La guía de tallas propia de la categoría. La heredada de la categoría padre no va aquí: la ficha la recibe
        // resuelta en ProductDto.sizeGuide.
        String sizeGuideImage,
        String sizeGuideText,
        // Productos asignados directamente a la categoría: todos en el panel, solo los activos en la API pública.
        long productsCount
) {
}
