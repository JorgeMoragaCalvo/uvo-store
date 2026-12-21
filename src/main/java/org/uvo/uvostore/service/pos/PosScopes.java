package org.uvo.uvostore.service.pos;

import org.uvo.uvostore.service.BusinessException;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Contrato v2 §3.2. Los permisos de la llave tienda→POS, tal como los manda AlfozAPI en el alta y en
 * {@code PUT …/pos-connection}. Los hace cumplir AlfozAPI ruta por ruta; la tienda solo los guarda para el panel, así
 * que no los compara con una lista cerrada: un permiso nuevo del contrato no debe dejar a la tienda sin poder
 * recibir el estado. Solo exige la forma ({@code catalog:read}, {@code precio_pos}).
 */
public final class PosScopes {

    static final Pattern SCOPE = Pattern.compile("^[a-z][a-z_]{0,29}(:[a-z][a-z_]{0,29})?$");
    static final int MAX = 30;

    private PosScopes() {
    }

    /**
     * Ordenados y sin repetir, separados por coma, o null si no vino la lista.
     *
     * @throws BusinessException si alguno no tiene la forma de un permiso o son demasiados
     */
    public static String normalize(Collection<String> scopes) {
        if (scopes == null) {
            return null;
        }
        if (scopes.size() > MAX) {
            throw new BusinessException("Demasiados permisos (máximo " + MAX + ").");
        }
        TreeSet<String> sorted = new TreeSet<>();
        for (String scope : scopes) {
            String trimmed = scope == null ? "" : scope.trim();
            if (!SCOPE.matcher(trimmed).matches()) {
                throw new BusinessException("Un permiso de la conexión no tiene un formato válido.");
            }
            sorted.add(trimmed);
        }
        return String.join(",", sorted);
    }

    /** La lista guardada, o vacía. */
    public static List<String> read(String stored) {
        if (stored == null || stored.isBlank()) {
            return List.of();
        }
        return Arrays.stream(stored.split(",")).filter(s -> !s.isBlank()).toList();
    }
}
