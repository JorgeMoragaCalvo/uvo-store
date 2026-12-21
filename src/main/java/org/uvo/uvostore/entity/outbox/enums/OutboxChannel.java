package org.uvo.uvostore.entity.outbox.enums;

/**
 * PROD-13b. Cada canal tiene su propio despacho, como mamparo: un POS que no contesta no puede dejar sin
 * salir los correos, y al revés. Es lo que hacían los dos ejecutores separados de R1, ahora con dos
 * trabajos programados en vez de dos colas en memoria.
 */
public enum OutboxChannel {
    POS,
    MAIL,
    /**
     * IMP-06. Los correos de acceso del panel (invitaciones y restablecimiento de contraseña). Aparte de {@link #MAIL}
     * para que una tanda grande de correos de pedidos no retrase un enlace que vence en una hora.
     */
    ACCESS,
    /**
     * S12. La descarga del PDF del documento de una venta web desde el POS (contrato v2 §6.7). Aparte de {@link #POS}
     * para que su contador de fallidas siga significando «ventas que el POS no tiene», y porque una lectura se reintenta
     * siempre, sin la cautela de una venta que emite un documento.
     */
    DOCUMENT,
    /**
     * F4 (S2). Los comandos de catálogo de la tienda al POS (contrato v2 §6). Aparte de {@link #POS} porque el POS los
     * deduplica por {@code command_id}: lo incierto se reintenta, sin la cautela de una venta que emite un documento.
     */
    CATALOG
}
