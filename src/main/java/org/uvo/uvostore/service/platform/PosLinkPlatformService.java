package org.uvo.uvostore.service.platform;

import org.uvo.uvostore.entity.pos.PosConnectionKey;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;

import java.time.Instant;
import java.util.List;

/**
 * Contrato v2 §3.3. Lo que AlfozAPI le entrega a la tienda sobre su conexión, por la API de plataforma: el estado (con
 * {@code seq}), la llave nueva de una rotación y la revocación de una llave. Las tres son idempotentes, porque AlfozAPI
 * las reintenta hasta recibir un 2xx.
 */
public interface PosLinkPlatformService {

    /**
     * Aplica un cambio de estado si su {@code seq} es mayor que el último aplicado; si no, no cambia nada y lo dice
     * ({@code applied = false}). {@code REVOCADA} revoca todas las llaves y desactiva la conexión, y es terminal.
     */
    PosLinkStateResponse updateConnection(Long storeId, UpdateCommand command);

    /** Instala la llave nueva de una rotación. Repetida con el mismo secreto no cambia nada. */
    PosKeyResponse installKey(Long storeId, InstallKeyCommand command);

    /** Revoca una llave en el acto. Revocar una ya revocada no cambia nada. */
    PosKeyResponse revokeKey(Long storeId, String keyId);

    record UpdateCommand(long seq, PosLinkState state, Integer contract, List<String> scopes, Instant changedAt) {
    }

    /** {@code toString} oculta el secreto. */
    record InstallKeyCommand(PosConnectionKey.Direction direction, String keyId, String secret, String previousKeyId,
                             Instant previousExpiresAt) {
        @Override
        public String toString() {
            return "InstallKeyCommand[direction=" + direction + ", keyId=" + keyId + ", previousKeyId=" + previousKeyId
                    + ", secret=***]";
        }
    }

    /** Nunca lleva un secreto. */
    record PosLinkStateResponse(Long storeId, Long companyId, String state, long seq, Integer contract,
                                List<String> scopes, boolean active, boolean applied) {
    }

    /** {@code changed}: si la llamada cambió algo; false en un reintento. */
    record PosKeyResponse(Long storeId, String keyId, String direction, boolean changed, boolean active) {
    }
}
