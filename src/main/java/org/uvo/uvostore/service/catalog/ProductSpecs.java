package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductSpec;
import org.uvo.uvostore.entity.catalog.SpecKeys;
import org.uvo.uvostore.service.BusinessException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Etapa 2 por rubro. Las características de un producto («Material: Algodón»): sus reglas, cómo se guardan y en qué orden
 * salen.
 *
 * <p>Un nombre puede repetirse con otro valor («Tipo de piel: Seca» y «Tipo de piel: Mixta»): así cada valor es una
 * opción del filtro de la tienda. Lo que no se repite es la misma pareja, tampoco con otras tildes o mayúsculas: en el
 * filtro sería la misma opción ({@link SpecKeys}).
 */
final class ProductSpecs {

    static final int MAX_SPECS = 30;
    static final int MAX_NAME = 60;
    static final int MAX_VALUE = 2000;

    private ProductSpecs() {
    }

    /** Las filas sin espacios sobrantes, o un rechazo. {@code null} (no llegaron) sigue siendo {@code null}. */
    static List<ProductSpecCommand> validated(List<ProductSpecCommand> specs) {
        if (specs == null) {
            return null;
        }
        if (specs.size() > MAX_SPECS) {
            throw new BusinessException("Un producto puede tener hasta " + MAX_SPECS + " características.");
        }
        List<ProductSpecCommand> clean = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ProductSpecCommand spec : specs) {
            String name = trim(spec == null ? null : spec.name());
            String value = trim(spec == null ? null : spec.value());
            if (name.isEmpty()) {
                throw new BusinessException(value.isEmpty() ? "Hay una característica vacía: complétala o quítala."
                        : "Indica el nombre de la característica «" + shorten(value) + "», por ejemplo «Material».");
            }
            if (value.isEmpty()) {
                throw new BusinessException("Indica el valor de la característica «" + shorten(name) + "».");
            }
            if (name.length() > MAX_NAME) {
                throw new BusinessException("El nombre de la característica «" + shorten(name) + "» puede tener hasta "
                        + MAX_NAME + " caracteres.");
            }
            if (value.length() > MAX_VALUE) {
                throw new BusinessException("El valor de «" + name + "» puede tener hasta " + MAX_VALUE + " caracteres.");
            }
            if (!seen.add(pairKey(name, value))) {
                throw new BusinessException("La característica «" + name + ": " + shorten(value) + "» está repetida.");
            }
            clean.add(new ProductSpecCommand(name, value));
        }
        return clean;
    }

    /** Reemplaza las del producto. {@code null} las conserva, y si llegan iguales no se escribe nada. */
    static void apply(Product product, List<ProductSpecCommand> validated) {
        if (validated == null || validated.equals(current(product))) {
            return;
        }
        product.getSpecs().clear();
        int order = 1;
        for (ProductSpecCommand command : validated) {
            ProductSpec spec = new ProductSpec();
            spec.setStore(product.getStore());
            spec.setProduct(product);
            spec.setName(command.name());
            spec.setValue(command.value());
            spec.setSortOrder(order++);
            product.getSpecs().add(spec);
        }
    }

    static List<ProductSpecDto> toDtos(Product product) {
        return ordered(product).stream().map(spec -> new ProductSpecDto(spec.getName(), spec.getValue())).toList();
    }

    private static List<ProductSpecCommand> current(Product product) {
        return ordered(product).stream().map(spec -> new ProductSpecCommand(spec.getName(), spec.getValue())).toList();
    }

    private static List<ProductSpec> ordered(Product product) {
        return product.getSpecs().stream().sorted(Comparator.comparingInt(ProductSpec::getSortOrder)).toList();
    }

    // Un nombre sin letras ni números no tiene clave: se compara tal cual.
    private static String pairKey(String name, String value) {
        String nameKey = SpecKeys.nameKey(name);
        return (nameKey == null ? name.toLowerCase(Locale.ROOT) : nameKey) + "\n" + SpecKeys.normalizedValue(value);
    }

    // Un textarea manda \r\n: con \n, el largo y la comparación son los mismos que ve el comerciante.
    private static String trim(String value) {
        return value == null ? "" : value.replace("\r\n", "\n").trim();
    }

    private static String shorten(String text) {
        return text.length() <= 40 ? text : text.substring(0, 40) + "…";
    }
}
