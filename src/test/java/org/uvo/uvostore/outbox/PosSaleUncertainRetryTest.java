package org.uvo.uvostore.outbox;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.service.outbox.OutboxStore;
import org.uvo.uvostore.service.outbox.PosSaleOutboxHandler;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosOrderNotifier;
import org.uvo.uvostore.service.pos.PosOrderPayloadMapper;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.service.outbox.OutboxResult;
import org.uvo.uvostore.service.pos.PosDelivery;
import org.uvo.uvostore.service.pos.PosLookup;
import org.uvo.uvostore.service.pos.PosOrderPayload;
import org.uvo.uvostore.service.pos.PosSaleRequest;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * F6. Una venta incierta se reintenta sola solo hacia una conexión activa con contrato 2, cuyo POS (AlfozAPI) ya
 * probó que una clave repetida no produce un segundo efecto. Con v1, o sin conexión activa, sigue la regla del
 * contrato v1 §10: queda para una persona.
 */
class PosSaleUncertainRetryTest {

    private final PosConnectionRepository connections = mock(PosConnectionRepository.class);
    private final PosSaleOutboxHandler handler = new PosSaleOutboxHandler(mock(PosOrderNotifier.class),
            mock(PosClient.class), mock(PosOrderPayloadMapper.class), mock(OutboxStore.class), connections);

    @Test
    @DisplayName("Contrato 2 activa: se reintenta; v1, inactiva o sin conexión: no")
    void onlyAnActiveV2ConnectionRetries() {
        assertThat(retriesWith(connection((short) 2, true))).isTrue();
        assertThat(retriesWith(connection(null, true))).isFalse();
        assertThat(retriesWith(connection((short) 1, true))).isFalse();
        assertThat(retriesWith(connection((short) 2, false))).isFalse();
        assertThat(retriesWith(null)).isFalse();
    }

    @Test
    @DisplayName("Un rechazo del POS guarda su código antes de quedar FAILED; sin código, SIN_CODIGO")
    void aRejectionRecordsItsCode() {
        PosOrderNotifier notifier = mock(PosOrderNotifier.class);
        PosClient client = mock(PosClient.class);
        OutboxStore store = mock(OutboxStore.class);
        PosSaleOutboxHandler sales = new PosSaleOutboxHandler(notifier, client, mock(PosOrderPayloadMapper.class), store,
                connections);
        PosConnection active = connection((short) 2, true);
        when(notifier.prepare(1L, 7L)).thenReturn(PosSaleRequest.ready(active, new PosOrderPayload("UVO-1:7", Map.of())));
        OutboxMessage sale = new OutboxMessage();
        sale.setId(5L);
        sale.setCompanyId(7L);
        sale.setPayload("{}");
        Order order = new Order();
        order.setId(1L);
        sale.setOrder(order);
        when(client.lookup(any(), any())).thenReturn(PosLookup.unknown("sin respuesta"));

        when(client.notifyOrder(any(), any(), any())).thenReturn(PosDelivery.rejected("HTTP 422 OUT_OF_STOCK", "OUT_OF_STOCK"));
        assertThat(sales.handle(sale).outcome()).isEqualTo(OutboxResult.Outcome.PERMANENT);
        verify(store).recordPosRejection(5L, "OUT_OF_STOCK");

        when(client.notifyOrder(any(), any(), any())).thenReturn(PosDelivery.rejected("HTTP 400", null));
        sales.handle(sale);
        verify(store).recordPosRejection(5L, OutboxMessage.NO_REJECTION_CODE);
    }

    private boolean retriesWith(PosConnection connection) {
        when(connections.findByCompanyId(7L)).thenReturn(Optional.ofNullable(connection));
        OutboxMessage sale = new OutboxMessage();
        sale.setCompanyId(7L);
        return handler.retriesUncertain(sale);
    }

    private static PosConnection connection(Short contract, boolean active) {
        PosConnection connection = PosConnection.builder().contract(contract).build();
        connection.setActive(active);
        return connection;
    }
}
