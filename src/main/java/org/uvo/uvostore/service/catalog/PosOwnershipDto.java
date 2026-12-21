package org.uvo.uvostore.service.catalog;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * {@code canPublish}: el producto no está en el POS y esta persona puede crearlo ahí (S4). {@code canAdjustStock}: su
 * stock se ajusta en el POS desde el panel (S6).
 *
 * POS-2. Qué campos de un producto gestiona UvoPOS, con los nombres del formulario del panel
 * ({@link PosOwnedField#formField}). Vacío si el producto no está sincronizado.
 *
 * <p>F4 (S3): {@code commandFields} son los campos del POS que esta persona puede editar ahora: se mandan a UvoPOS como
 * comando y la tienda los cambia cuando el POS confirma. {@code lockedFields} son los que siguen bloqueados. Con un
 * cambio pendiente o en conflicto, {@code command} lo describe y los campos vuelven a estar bloqueados hasta que se
 * resuelva.
 *
 * <p>Va aparte de {@code ProductDto} a propósito: ese DTO también lo sirve la API pública del storefront, y
 * esto solo le interesa al panel.
 */
public record PosOwnershipDto(List<String> lockedFields, List<String> commandFields, PendingCommand command,
                              boolean canPublish, boolean canAdjustStock) {

    public PosOwnershipDto(List<String> lockedFields) {
        this(lockedFields, List.of(), null, false, false);
    }

    /**
     * El cambio abierto más reciente: {@code PENDING} (esperando a UvoPOS), {@code CONFLICT} (con
     * {@code conflict.fields.<campo>.{base, mine, theirs}}) o {@code REJECTED} (con {@code error}).
     * {@code sendFailed} dice que el envío se rindió y se reintenta desde «Envíos fallidos».
     */
    public record PendingCommand(Long id, String kind, String status, Map<String, Object> changes,
                                 Map<String, Object> conflict, String error, boolean sendFailed, Instant createdAt) {
    }
}
