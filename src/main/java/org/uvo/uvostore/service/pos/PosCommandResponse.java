package org.uvo.uvostore.service.pos;

import java.time.Duration;
import java.util.Map;

/**
 * F4 (S2). Lo que respondió AlfozAPI a un comando de catálogo (contrato v2 §6).
 *
 * <ul>
 *   <li>{@link Outcome#APPLIED}: 2xx; {@code data} trae {@code state} (§5.1) y {@code duplicate}.</li>
 *   <li>{@link Outcome#CONFLICT}: {@code 409 VERSION_CONFLICT}; {@code details.current} es el estado vigente.</li>
 *   <li>{@link Outcome#REJECTED}: un 4xx que repetir no arregla (SKU tomado, validación, permiso).</li>
 *   <li>{@link Outcome#RETRY}: no se sabe o no llegó (red, 408, 429, 5xx, {@code IN_PROGRESS},
 *       {@code CONNECTION_PAUSED}). El POS deduplica por {@code command_id}, así que reenviar es seguro.</li>
 * </ul>
 */
public record PosCommandResponse(Outcome outcome, int status, String code, String message, Map<String, Object> data,
                                 Map<String, Object> details, Duration retryAfter) {

    public enum Outcome { APPLIED, CONFLICT, REJECTED, RETRY }

    public static PosCommandResponse retry(String message) {
        return new PosCommandResponse(Outcome.RETRY, 0, null, message, null, null, null);
    }

    public String describe() {
        StringBuilder text = new StringBuilder();
        if (status > 0) {
            text.append("HTTP ").append(status);
        }
        if (code != null) {
            text.append(text.isEmpty() ? "" : " ").append(code);
        }
        if (message != null) {
            text.append(text.isEmpty() ? "" : ": ").append(message.length() > 300 ? message.substring(0, 300) + "…" : message);
        }
        return text.toString();
    }
}
