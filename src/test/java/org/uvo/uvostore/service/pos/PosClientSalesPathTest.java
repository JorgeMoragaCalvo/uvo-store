package org.uvo.uvostore.service.pos;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.uvo.uvostore.entity.pos.PosConnection;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La venta de una conexión v2 va por la ruta de la integración: AlfozAPI solo escucha
 * {@code /api/v1/integraciones/ecommerce/orders/external} con contrato 2. Lo encontró la prueba de carga con los tres
 * sistemas levantados: con la ruta v1, ninguna venta web de una conexión v2 llegaba al POS.
 */
class PosClientSalesPathTest {

    @Test
    @DisplayName("Una conexión v2 manda la venta por la ruta de la integración; una v1, por la de siempre")
    void theSalePathFollowsTheContract() {
        PosConnection v1 = PosConnection.builder().build();
        PosConnection v2 = PosConnection.builder().contract((short) 2).build();

        assertThat(PosClient.salesPath(v1)).isEqualTo("orders/external");
        assertThat(PosClient.salesPath(v2)).isEqualTo("integraciones/ecommerce/orders/external");
    }
}
