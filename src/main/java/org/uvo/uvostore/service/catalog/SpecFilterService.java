package org.uvo.uvostore.service.catalog;

import java.util.List;

public interface SpecFilterService {

    /** Las características usadas en la tienda: primero las que filtran, en su orden, y después las demás por uso. */
    List<SpecFilterDto> list();

    /** Reemplaza las que filtran por estas claves, en este orden. */
    List<SpecFilterDto> replace(List<String> keys);
}
