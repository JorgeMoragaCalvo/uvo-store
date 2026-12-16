package org.uvo.uvostore.service.catalog;

import java.util.List;

/** Las marcas de la tienda, que el panel administra. La tienda pública las recibe dentro de cada producto. */
public interface BrandService {
    List<BrandDto> listAll();
    BrandDto createBrand(String name);
    BrandDto renameBrand(Long id, String name);
    void deleteBrand(Long id);
}
