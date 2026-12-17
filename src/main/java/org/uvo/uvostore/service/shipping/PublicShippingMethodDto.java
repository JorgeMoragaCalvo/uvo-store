package org.uvo.uvostore.service.shipping;

// GAP-18. Un método de envío tal como lo describe la política de envíos del storefront: sin código, sin
// transportista y sin credenciales, solo lo que el comprador lee. `pickup`: se retira en la tienda (Etapa 5 por rubro; el
// formulario de producto avisa si un producto es solo retiro y la tienda no tiene ninguno).
public record PublicShippingMethodDto(String name, String description, Integer minDeliveryDays, Integer maxDeliveryDays,
                                      boolean pickup) {
}
