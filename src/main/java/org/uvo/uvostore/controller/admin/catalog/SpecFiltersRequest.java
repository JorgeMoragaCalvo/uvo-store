package org.uvo.uvostore.controller.admin.catalog;

import java.util.List;

/** Las claves de las características que filtran, en el orden en que las muestra la tienda. */
public record SpecFiltersRequest(List<String> filters) {
}
