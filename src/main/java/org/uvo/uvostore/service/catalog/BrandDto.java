package org.uvo.uvostore.service.catalog;

/** Una marca en el panel. {@code productsCount} cuenta también los descontinuados: son los que impiden eliminarla. */
public record BrandDto(Long id, String name, String slug, long productsCount) {
}
