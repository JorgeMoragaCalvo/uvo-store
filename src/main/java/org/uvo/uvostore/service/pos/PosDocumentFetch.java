package org.uvo.uvostore.service.pos;

import java.time.Duration;

/**
 * S12, contrato v2 §6.7. Cómo terminó pedirle al POS el PDF del documento de una venta. Es una lectura: repetirla no
 * tiene efectos, así que lo que no es {@link Status#OK} se separa solo en «reintentar» y «no va a cambiar».
 *
 * @param pdf        los bytes, solo con {@link Status#OK}
 * @param retryAfter el {@code Retry-After} del POS, si lo mandó
 */
public record PosDocumentFetch(Status status, byte[] pdf, String detail, Duration retryAfter) {

    public enum Status {
        /** El PDF. */
        OK,
        /** {@code 409 DOCUMENT_NOT_ISSUED}: el documento todavía no se emite. Se vuelve a pedir más tarde. */
        NOT_ISSUED,
        /** {@code 404 NOT_PROCESSED}: el POS no tiene esa venta. Reintentar no cambia nada. */
        NOT_FOUND,
        /** El POS rechazó la petición (firma, permiso, validación) o respondió algo que no es un PDF. */
        REJECTED,
        /** Red, timeout, 408, 429, 5xx, o un 404 sin código (la ruta no está publicada para nosotros). */
        RETRYABLE
    }

    public static PosDocumentFetch ok(byte[] pdf) {
        return new PosDocumentFetch(Status.OK, pdf, null, null);
    }

    public static PosDocumentFetch of(Status status, String detail) {
        return new PosDocumentFetch(status, null, detail, null);
    }

    public static PosDocumentFetch retryable(String detail, Duration retryAfter) {
        return new PosDocumentFetch(Status.RETRYABLE, null, detail, retryAfter);
    }
}
