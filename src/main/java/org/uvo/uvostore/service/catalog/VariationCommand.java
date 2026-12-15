package org.uvo.uvostore.service.catalog;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Una variante como la envía el panel. Qué significa un nulo depende del campo y de si se crea o se edita:
 *
 * <ul>
 *   <li>{@code attributeValueIdsByAttributeId}: id del atributo → id de su valor. Al crear es obligatorio, con al menos
 *       uno. Al editar, nulo o vacío conserva los valores guardados.</li>
 *   <li>{@code price}, {@code stock} y {@code sku}: al editar, nulo conserva lo guardado. Es lo que envía el panel por una
 *       variante vinculada a un Producto del POS, que no puede cambiarlos. Al crear, el precio es obligatorio, el stock
 *       nulo queda en 0 y el SKU vacío se genera del SKU del padre y los valores.</li>
 *   <li>{@code compareAtPrice} (el «precio normal» tachado), {@code weight} e {@code imageId} se reemplazan siempre: nulo
 *       los borra. {@code imageId} es una de las fotos del propio producto.</li>
 *   <li>{@code active}: nulo conserva el estado; al crear, nulo es activa.</li>
 * </ul>
 */
public record VariationCommand(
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
