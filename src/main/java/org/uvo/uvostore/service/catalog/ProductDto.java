package org.uvo.uvostore.service.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record ProductDto(
        Long id,
        String name,
        String slug,
        String shortDescription,
        String description,
        String productType,
        String sku,
        // F11: `price` es el precio VIGENTE (con la oferta aplicada si la hay) y `compareAtPrice` el
        // habitual cuando hay algo que tachar, o null. Es el mismo convenio que ya usaba
        // ProductVariationDto, para que el storefront pinte las dos mitades del catálogo igual.
        BigDecimal price,
        BigDecimal compareAtPrice,
        String formattedPrice,
        int stock,
        boolean inStock,
        boolean manageStock,
        String featuredImage,
        List<ProductImageDto> images,
        boolean active,
        boolean featured,
        String metaTitle,
        String metaDescription,
        CategoryRefDto category,
        // Etapa 2 por rubro: la marca, o null. Su slug es el valor del filtro `brand` del listado.
        BrandRefDto brand,
        List<ProductVariationDto> variations,
        Integer variationsCount,
        // Etapa 1 por rubro: los grupos de opciones de la ficha (Color, Talla) con los valores de las variantes activas,
        // ya ordenados. Vacía en un producto simple. `variations[].attributes` y `attributeIds` siguen igual.
        List<VariantOptionDto> variantOptions,
        // Etapa 2 por rubro: las características, en el orden del comerciante. Un nombre puede repetirse con otro valor.
        List<ProductSpecDto> specs,
        // Etapa 5 por rubro: la guía de tallas de su categoría, o la de la categoría padre más cercana que tenga. Solo viene
        // en la ficha (GET /api/v1/products/{slug}): en los listados es null, porque buscarla cuesta consultas por producto.
        SizeGuideDto sizeGuide,
        // Etapa 5 por rubro: kilos, de un producto simple; en uno con variantes va en cada variante.
        BigDecimal weight,
        // Etapa 5 por rubro: no se despacha, solo se retira en la tienda.
        boolean pickupOnly,
        Instant createdAt,
        Instant updatedAt
) {
}
