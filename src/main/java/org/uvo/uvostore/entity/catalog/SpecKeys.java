package org.uvo.uvostore.entity.catalog;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Etapa 3 por rubro. Las claves con que la tienda filtra por características: el nombre y el valor sin tildes y en
 * minúsculas, para que «Algodón» y «algodon» sean una sola opción.
 *
 * <p>V42 completó con la misma regla, en SQL, las filas que ya existían: si cambia aquí, las guardadas quedan con la
 * anterior y hay que recalcularlas en una migración.
 */
public final class SpecKeys {

    /** Un valor más largo se lee en la ficha, pero no sirve como opción de filtro. Es el ancho de {@code value_key}. */
    public static final int MAX_VALUE_KEY = 100;

    private SpecKeys() {
    }

    /** «Tipo de piel» → {@code tipo-de-piel}, como el slug de un atributo. {@code null} si no tiene letras ni números. */
    public static String nameKey(String name) {
        String key = plain(name).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return key.isEmpty() ? null : key;
    }

    /** La clave guardada del valor, o {@code null} si es demasiado largo para ser una opción. */
    public static String valueKey(String value) {
        String key = normalizedValue(value);
        return key.isEmpty() || key.length() > MAX_VALUE_KEY ? null : key;
    }

    /** El valor sin tildes, en minúsculas y con un solo espacio. Conserva los signos: «A+++» no es lo mismo que «A». */
    public static String normalizedValue(String value) {
        return plain(value).replaceAll("[\\s\\u00A0]+", " ").strip();
    }

    private static String plain(String text) {
        return text == null ? ""
                : Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
