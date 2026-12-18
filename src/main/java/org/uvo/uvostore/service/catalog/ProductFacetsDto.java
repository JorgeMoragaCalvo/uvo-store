package org.uvo.uvostore.service.catalog;

import java.util.List;

/** Etapa 3 por rubro. Las opciones de los filtros de la tienda, con cuántos productos tiene cada una. */
public record ProductFacetsDto(List<FacetOptionDto> brands, List<FacetGroupDto> attributes, List<FacetGroupDto> specs) {
}
