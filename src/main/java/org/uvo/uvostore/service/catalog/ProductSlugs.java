package org.uvo.uvostore.service.catalog;

import org.springframework.stereotype.Component;
import org.uvo.uvostore.repository.ProductRepository;

/**
 * POS-6 y V40. Un slug libre en la tienda para un producto: el del nombre, o {@code -2}, {@code -3}… si ya lo usa
 * otro. Un nombre que no deja nada da {@code producto}. El propio producto no cuenta al renombrar
 * ({@code selfId}), para que conserve su slug si sigue libre.
 *
 * <p>Nació en {@code PosCatalogWriter} para la carga del POS. Desde V40 también lo usa el panel: un producto
 * descontinuado conserva su slug, y crear otro con el mismo nombre chocaba con {@code UNIQUE(store_id, slug)}
 * como un 500.
 */
@Component
public class ProductSlugs {

    private final ProductRepository productRepository;

    public ProductSlugs(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public String unique(Long storeId, String name, Long selfId) {
        String base = ProductServiceImpl.slugify(name);
        if (base.isEmpty()) {
            base = "producto";
        }
        String candidate = base;
        for (int suffix = 2; taken(storeId, candidate, selfId); suffix++) {
            candidate = base + "-" + suffix;
        }
        return candidate;
    }

    private boolean taken(Long storeId, String slug, Long selfId) {
        return selfId == null
                ? productRepository.existsByStoreIdAndSlug(storeId, slug)
                : productRepository.existsByStoreIdAndSlugAndIdNot(storeId, slug, selfId);
    }
}
