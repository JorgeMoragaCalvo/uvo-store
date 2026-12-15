package org.uvo.uvostore.service.catalog;

import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductVariationRepository;
import org.uvo.uvostore.service.BusinessException;

import java.util.List;
import java.util.Locale;

/**
 * Etapa 1 por rubro. Un SKU identifica una sola cosa en la tienda: un producto o una variante. La base solo lo exige
 * dentro de cada tabla ({@code UNIQUE(store_id, sku)} en las dos), así que un producto simple podía tomar el SKU de una
 * variante, y al revés, y el comerciante no sabía cuál de los dos había vendido. Lo usan el producto
 * ({@code ProductServiceImpl}) y la variante ({@code ProductVariationServiceImpl}), con los mensajes de V40.
 */
@Component
public class SkuGuard {

    private final ProductRepository productRepository;
    private final ProductVariationRepository variationRepository;

    public SkuGuard(ProductRepository productRepository, ProductVariationRepository variationRepository) {
        this.productRepository = productRepository;
        this.variationRepository = variationRepository;
    }

    /**
     * Rechaza un SKU que ya usa otro producto u otra variante de la tienda. {@code selfProductId} y
     * {@code selfVariationId} son el propio registro, que no cuenta al editarlo. Un SKU vacío no se comprueba.
     */
    public void requireFree(Long storeId, String sku, Long selfProductId, Long selfVariationId) {
        if (sku == null || sku.isBlank()) {
            return;
        }
        productRepository.findByStoreIdAndSku(storeId, sku)
                .filter(other -> !other.getId().equals(selfProductId))
                .ifPresent(other -> {
                    throw new BusinessException(other.isDiscontinued()
                            ? "El SKU " + sku + " lo usa el producto descontinuado «" + other.getName()
                                    + "». Restáuralo desde el filtro «Descontinuados» o usa otro SKU."
                            : "El SKU " + sku + " ya lo usa el producto «" + other.getName() + "».");
                });
        variationRepository.findByStoreIdAndSku(storeId, sku)
                .filter(other -> !other.getId().equals(selfVariationId))
                .ifPresent(other -> {
                    throw new BusinessException("El SKU " + sku + " ya lo usa la variante «"
                            + VariantOptions.nameWithVariant(other.getProduct().getName(), other) + "».");
                });
    }

    /**
     * El SKU de una variante que llega sin uno: el del padre y los valores, en mayúsculas
     * ({@code VAR-K3J9Q2ZD-ROJO-M}). Si está ocupado se le agrega {@code -2}, {@code -3}…
     */
    public String generate(Long storeId, String parentSku, List<AttributeValue> orderedValues) {
        StringBuilder base = new StringBuilder(parentSku == null || parentSku.isBlank() ? "VAR" : parentSku.trim());
        for (AttributeValue value : orderedValues) {
            String part = value.getSlug() == null || value.getSlug().isBlank()
                    ? ProductServiceImpl.slugify(value.getValue())
                    : value.getSlug();
            if (!part.isEmpty()) {
                base.append('-').append(part.toUpperCase(Locale.ROOT));
            }
        }
        String candidate = base.toString();
        for (int suffix = 2; taken(storeId, candidate); suffix++) {
            candidate = base + "-" + suffix;
        }
        return candidate;
    }

    private boolean taken(Long storeId, String sku) {
        return productRepository.existsByStoreIdAndSku(storeId, sku) || variationRepository.existsByStoreIdAndSku(storeId, sku);
    }
}
