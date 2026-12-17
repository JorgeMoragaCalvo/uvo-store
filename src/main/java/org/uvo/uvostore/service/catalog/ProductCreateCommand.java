package org.uvo.uvostore.service.catalog;

import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

// Mirrors every field ProductCreate.php's save() actually persists
// (app/Livewire/Admin/Products/ProductCreate.php:143-177), split from the Livewire component's
// live-bound properties into one command record. sku/price/stock/manageStock only apply to
// simple products (Laravel only validates/assigns them when product_type === 'simple') — pass
// null/default for variable products, ProductServiceImpl.createVariableProduct ignores them.
public record ProductCreateCommand(
        String name,
        String shortDescription,
        String description,
        Long categoryId,
        // Etapa 2 por rubro. Como la categoría: null deja el producto sin marca.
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
        // null: al crear cuenta como true (el valor por defecto); al actualizar conserva el guardado.
        Boolean manageStock,
        // Etapa 2 por rubro. null conserva las características guardadas; una lista vacía las borra.
        List<ProductSpecCommand> specs,
        // Etapa 5 por rubro. Kilos, para las tarifas por peso; solo en un producto simple. null conserva el guardado.
        BigDecimal weight,
        // Etapa 5 por rubro. No se despacha. null conserva lo guardado (y un producto nuevo sí se despacha).
        Boolean pickupOnly,
        MultipartFile featuredImage,
        List<MultipartFile> images
) {
}
