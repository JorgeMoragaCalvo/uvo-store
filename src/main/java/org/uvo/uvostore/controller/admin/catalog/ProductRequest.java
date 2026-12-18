package org.uvo.uvostore.controller.admin.catalog;

import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record ProductRequest(
        String productType, // "simple" | "variable"
        String name,
        String shortDescription,
        String description,
        Long categoryId,
        Long brandId,
        String posProductId,
        boolean active,
        boolean isFeatured,
        String metaTitle,
        String metaDescription,
        boolean isNew,
        LocalDate newUntil,
        int sortOrder,
        boolean isOnSale,
        BigDecimal salePrice,
        Integer discountPercentage,
        Instant saleStartsAt,
        Instant saleEndsAt,
        String sku,
        BigDecimal price,
        Integer stock,
        // POS-2: Boolean y no boolean. El formulario no envía los campos que gestiona UvoPOS, y un primitivo
        // ausente no se enlaza: el multipart entero respondía 400 antes de llegar al servicio.
        Boolean manageStock,
        // Etapa 2 por rubro. Las características en un solo campo, como JSON: [{"name":"Material","value":"Algodón"}].
        // Con un campo por dato (specs[0].name…) el formulario pasaba de las 50 partes que acepta Tomcat
        // (server.tomcat.max-part-count) y se rechazaba entero. Si no llega, se conservan; "[]" las borra.
        String specs,
        // Etapa 5 por rubro. Si no llegan, se conservan los guardados. El peso es de un producto simple: en uno con variantes
        // va en cada variante.
        BigDecimal weight,
        Boolean pickupOnly,
        MultipartFile featuredImage,
        List<MultipartFile> images
) {
}
