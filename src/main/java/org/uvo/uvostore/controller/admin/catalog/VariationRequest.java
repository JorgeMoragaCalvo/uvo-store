package org.uvo.uvostore.controller.admin.catalog;

import java.math.BigDecimal;
import java.util.Map;

/** Lo que significa un nulo en cada campo está en {@link org.uvo.uvostore.service.catalog.VariationCommand}. */
public record VariationRequest(
        Map<Long, Long> attributeValueIdsByAttributeId,
        BigDecimal price,
        Integer stock,
        String sku,
        BigDecimal compareAtPrice,
        BigDecimal weight,
        Long imageId,
        Boolean active
) {
}
