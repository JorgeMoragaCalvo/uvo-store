package org.uvo.uvostore.entity.order.enums;

/**
 * S12, contrato v2 §8.3. El estado del documento que el POS emite por una venta web. Los nombres son los del contrato
 * y los de la CHECK de V42 ({@code order_pos_documents_status_valid}): agregar uno pide migración (B6).
 */
public enum PosDocumentStatus {
    /** El DTE (39 o 41) todavía no se emite: AlfozAPI lo tiene en su cola o en la bandeja manual. */
    PENDIENTE,
    EMITIDO,
    /** La emisión falló (sin folios, certificado vencido, rechazo del SII). La venta sigue en pie. */
    ERROR,
    /** La reversa de un 999 (§9). */
    ANULADO
}
