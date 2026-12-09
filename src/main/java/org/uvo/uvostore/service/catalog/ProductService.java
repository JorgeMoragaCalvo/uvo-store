package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.entity.catalog.Product;

import java.util.List;

public interface ProductService {

    Product createSimpleProduct(ProductCreateCommand command);
    Product createVariableProduct(ProductCreateCommand command, List<VariationCommand> variations);
    Product updateProduct(Long productId, ProductCreateCommand command);
    // V40. Lo borra si nadie lo usa; si tiene órdenes o vínculo con el POS, lo descontinúa.
    DeletionOutcome deleteProduct(Long productId);
    Product restoreProduct(Long productId);

    // Ports ProductIndexPro::toggleActive()/toggleFeatured() — single-field flips, no other
    // side effects.
    Product toggleActive(Long productId);
    Product toggleFeatured(Long productId);
}
