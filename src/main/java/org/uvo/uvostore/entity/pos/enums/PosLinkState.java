package org.uvo.uvostore.entity.pos.enums;

/**
 * Contrato v2 §3.1. El estado de la conexión tal como lo gobierna AlfozAPI. {@code PROVISIONANDO} no llega nunca a la
 * tienda: es el estado de antes de que exista. El CHECK de V48 lista los mismos valores.
 */
public enum PosLinkState {
    VINCULANDO,
    ACTIVA,
    PAUSADA,
    /** Terminal: las llaves se revocan y la conexión se desactiva. */
    REVOCADA
}
