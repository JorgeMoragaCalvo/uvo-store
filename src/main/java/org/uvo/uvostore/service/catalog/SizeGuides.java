package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.entity.catalog.Category;

import java.util.HashSet;
import java.util.Set;

/**
 * Etapa 5 por rubro. Qué guía de tallas le toca a una categoría: la suya o, si no tiene, la de la categoría padre más
 * cercana que tenga. Así una guía en «Mujer» cubre Poleras, Vestidos y las demás.
 *
 * <p>No mira si la categoría que la presta está activa: desactivarla la saca del menú, pero la guía sigue sirviendo a los
 * productos de sus subcategorías, que se siguen vendiendo.
 */
final class SizeGuides {

    private SizeGuides() {
    }

    static SizeGuideDto of(Category category, FileStorageService fileStorageService) {
        // `visited` corta un ciclo que ya exista en los datos, igual que CategoryServiceImpl.rejectCycle.
        Set<Long> visited = new HashSet<>();
        for (Category current = category; current != null && visited.add(current.getId()); current = current.getParent()) {
            if (current.getSizeGuideImage() != null) {
                return new SizeGuideDto(fileStorageService.publicUrl(current.getSizeGuideImage()), current.getSizeGuideText());
            }
        }
        return null;
    }
}
