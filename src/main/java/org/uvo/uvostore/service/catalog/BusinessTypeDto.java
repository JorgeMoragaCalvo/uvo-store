package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.entity.tenant.enums.BusinessType;

import java.util.List;

/**
 * Etapa 4 por rubro. El rubro de la tienda y lo que se le sugiere.
 *
 * @param attributes los atributos que faltan o a los que les faltan valores; vacío si ya está todo
 * @param filters    las características que se encenderían como filtro
 * @param benefits   los de la plantilla, todos: el panel llena con ellos los beneficios vacíos
 */
public record BusinessTypeDto(BusinessType businessType, List<MissingAttribute> attributes, List<String> filters,
                              List<BusinessTemplate.Benefit> benefits) {

    /**
     * @param name     el de la tienda, si el atributo ya existe: pudo renombrarlo
     * @param existing ya existe y solo se le agregan valores
     * @param values   los que se crearían; vacío en un atributo nuevo que la tienda completa a su gusto (Tono)
     */
    public record MissingAttribute(String name, boolean existing, List<BusinessTemplate.SuggestedValue> values) {
    }
}
