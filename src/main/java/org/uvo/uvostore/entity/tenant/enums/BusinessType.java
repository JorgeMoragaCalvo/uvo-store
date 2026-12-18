package org.uvo.uvostore.entity.tenant.enums;

/**
 * Etapa 4 por rubro. El rubro de la tienda: decide qué atributos, características, filtros y beneficios se le sugieren
 * ({@code src/main/resources/rubros}). No limita lo que puede vender.
 *
 * <p>Una constante nueva necesita su plantilla, su nombre en {@code frontend/src/utils/businessTypes.ts} y una migración
 * que la agregue al {@code CHECK} {@code stores_business_type_valid}. {@code BusinessTemplatesTest} y
 * {@code AuditCatalogConsistencyTest} fallan si falta algo.
 */
public enum BusinessType {
    APPAREL,
    FOOTWEAR,
    COSMETICS,
    HARDWARE,
    /** Alimentos: chocolatería, pastelería, café y otros. Desde V46. */
    FOOD,
    /** Sin sugerencias. Es el valor de las tiendas anteriores a V43 y de un alta que no dice el rubro. */
    OTHER
}
