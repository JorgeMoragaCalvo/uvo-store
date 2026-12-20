package org.uvo.uvostore.service.catalog;

public interface ProductFacetService {

    /** Las opciones de marca, atributos y características para los mismos filtros que recibe el listado. */
    ProductFacetsDto facets(ProductSearchCriteria criteria);
}
