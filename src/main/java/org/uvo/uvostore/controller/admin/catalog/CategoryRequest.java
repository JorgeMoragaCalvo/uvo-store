package org.uvo.uvostore.controller.admin.catalog;

import org.springframework.web.multipart.MultipartFile;

public record CategoryRequest(
        String name,
        String description,
        Long parentId,
        boolean active,
        int sortOrder,
        boolean isFeatured,
        String icon,
        MultipartFile image,
        // V44. La guía de tallas. Sin archivo se conserva la guardada; para quitarla, DELETE /{id}/size-guide. El texto
        // ausente también se conserva, y vacío se borra.
        MultipartFile sizeGuideImage,
        String sizeGuideText
) {
}
