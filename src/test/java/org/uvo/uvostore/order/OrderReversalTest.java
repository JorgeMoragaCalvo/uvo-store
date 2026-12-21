package org.uvo.uvostore.order;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.OrderItem;
import org.uvo.uvostore.entity.order.OrderReversal;
import org.uvo.uvostore.entity.order.enums.FulfillmentStatus;
import org.uvo.uvostore.entity.order.enums.OrderStatus;
import org.uvo.uvostore.entity.order.enums.PaymentMethodType;
import org.uvo.uvostore.entity.order.enums.PaymentStatus;
import org.uvo.uvostore.entity.order.enums.ReversalReason;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxStatus;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.ProductSyncMapping;
import org.uvo.uvostore.entity.pos.enums.SyncDirection;
import org.uvo.uvostore.entity.pos.enums.SyncStatus;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.OrderReversalRepository;
import org.uvo.uvostore.repository.OrderStatusHistoryRepository;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.repository.PosConnectionKeyRepository;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductSyncMappingRepository;
import org.uvo.uvostore.service.outbox.OutboxResult;
import org.uvo.uvostore.service.outbox.OutboxService;
import org.uvo.uvostore.service.outbox.PosReversalOutboxHandler;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosDelivery;
import org.uvo.uvostore.service.pos.PosIntegrationPolicy;
import org.uvo.uvostore.service.pos.PosOrderPayloadMapper;
import org.uvo.uvostore.support.IntegrationTestSupport;
import org.uvo.uvostore.support.PosSigning;
import org.uvo.uvostore.support.WithPosIntegration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S7, contrato v2 §9. Un reembolso o una cancelación deshace parte de la venta: la tienda registra qué líneas volvieron,
 * mueve su stock y, si la venta está en el POS, le encola la reversa.
 *
 * <p>La orden: 3 × A a 10.000, 1 × B a 5.000 y 3.000 de envío (38.000, precios con IVA incluido), cobrada por
 * transferencia, con el stock ya descontado (A quedó en 7 y B en 9) y la venta entregada al POS.
 */
@WithPosIntegration
class OrderReversalTest extends IntegrationTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private ProductRepository productRepository;
    @Autowired
    private ProductSyncMappingRepository mappingRepository;
    @Autowired
    private PosConnectionRepository connectionRepository;
    @Autowired
    private PosConnectionKeyRepository keyRepository;
    @Autowired
    private OutboxMessageRepository outboxRepository;
    @Autowired
    private OrderReversalRepository reversalRepository;
    @Autowired
    private OrderStatusHistoryRepository historyRepository;
    @Autowired
    private PosIntegrationPolicy posPolicy;
    @PersistenceContext
    private EntityManager entityManager;

    private Store store;
    private User admin;
    private String token;
    private PosConnection connection;
    private Product productA;
    private Product productB;
    private Long externalA;
    private Long externalB;
    private Order order;
    private OrderItem itemA;
    private OrderItem itemB;

    @BeforeEach
    void setUp() throws Exception {
        store = createStore("reversa");
        admin = createAdmin(store, "reversa");
        token = loginAdmin(store, admin);
        connection = connection(store);
        productA = createProduct(store, createCategory(store, "Rev"), "A", new BigDecimal("10000"));
        productB = createProduct(store, createCategory(store, "Rev2"), "B", new BigDecimal("5000"));
        externalA = mapping(productA);
        externalB = mapping(productB);
        setStock(productA, 7);
        setStock(productB, 9);
        order = order(OutboxStatus.SENT);
        itemA = order.getItems().get(0);
        itemB = order.getItems().get(1);
    }

    @Test
    @DisplayName("Reembolso parcial por líneas con devolución a bodega: monto calculado, stock de vuelta y reversa encolada")
    void aPartialRefundByLinesReturnsStockAndQueuesTheReversal() throws Exception {
        refund("{\"reason\":\"Talla equivocada\",\"lines\":[{\"orderItemId\":" + itemA.getId()
                + ",\"quantity\":1}],\"restock\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundedAmount").value(10000))
                .andExpect(jsonPath("$.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.items[?(@.id == " + itemA.getId() + ")].refundableQuantity").value(contains(2)))
                .andExpect(jsonPath("$.items[?(@.id == " + itemA.getId() + ")].refundableAmount").value(contains(20000)))
                .andExpect(jsonPath("$.items[?(@.id == " + itemB.getId() + ")].refundableQuantity").value(contains(1)))
                .andExpect(jsonPath("$.refundableShipping").value(3000));

        assertThat(stockOf(productA)).isEqualTo(8);
        assertThat(stockOf(productB)).isEqualTo(9);

        List<OrderReversal> reversals = reversalRepository.findByOrderIdOrderBySeqAsc(order.getId());
        assertThat(reversals).singleElement().satisfies(r -> {
            assertThat(r.getSeq()).isEqualTo(1);
            assertThat(r.getReason()).isEqualTo(ReversalReason.REEMBOLSO);
            assertThat(r.isRestock()).isTrue();
            assertThat(r.getTotal()).isEqualByComparingTo("10000");
        });

        JsonNode body = reversalBody(1);
        String saleKey = PosOrderPayloadMapper.idempotencyKey(order.getOrderNumber(), connection.getCompanyId());
        assertThat(body.get("reversal_key").asString()).isEqualTo(saleKey + ":R1");
        assertThat(body.get("reason").asString()).isEqualTo("REEMBOLSO");
        assertThat(body.get("restock").asBoolean()).isTrue();
        assertThat(body.get("lines")).hasSize(1);
        assertThat(body.get("lines").get(0).get("product_id").asLong()).isEqualTo(externalA);
        assertThat(body.get("lines").get(0).get("quantity").asInt()).isEqualTo(1);
        assertThat(body.get("lines").get(0).get("amount").asLong()).isEqualTo(10000);
        assertThat(body.get("shipping_amount").asLong()).isZero();
        assertThat(body.get("total").asLong()).isEqualTo(10000);
        assertThat(body.get("actor").get("store").asString()).isEqualTo(store.getSlug());
        assertThat(body.get("actor").get("email").asString()).isEqualTo(admin.getEmail());
    }

    @Test
    @DisplayName("Sin devolución a bodega el stock no se mueve; el envío se devuelve con su monto")
    void withoutRestockStockStaysAndShippingIsRefunded() throws Exception {
        refund("{\"reason\":\"Llegó dañado\",\"lines\":[{\"orderItemId\":" + itemB.getId()
                + ",\"quantity\":1}],\"returnShipping\":true,\"restock\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundedAmount").value(8000))
                .andExpect(jsonPath("$.refundableShipping").value(0));

        assertThat(stockOf(productB)).isEqualTo(9);
        JsonNode body = reversalBody(1);
        assertThat(body.get("restock").asBoolean()).isFalse();
        assertThat(body.get("lines").get(0).get("product_id").asLong()).isEqualTo(externalB);
        assertThat(body.get("lines").get(0).get("amount").asLong()).isEqualTo(5000);
        assertThat(body.get("shipping_amount").asLong()).isEqualTo(3000);
        assertThat(body.get("total").asLong()).isEqualTo(8000);
    }

    @Test
    @DisplayName("Más unidades de las que quedan, una línea ajena o un monto que no cuadra son 400")
    void invalidLinesAre400() throws Exception {
        refund("{\"reason\":\"x\",\"lines\":[{\"orderItemId\":" + itemA.getId() + ",\"quantity\":4}]}")
                .andExpect(status().isBadRequest());
        refund("{\"reason\":\"x\",\"lines\":[{\"orderItemId\":999999999,\"quantity\":1}]}")
                .andExpect(status().isBadRequest());
        refund("{\"reason\":\"x\",\"amount\":9000,\"lines\":[{\"orderItemId\":" + itemA.getId() + ",\"quantity\":1}]}")
                .andExpect(status().isBadRequest());
        assertThat(reversalRepository.findByOrderIdOrderBySeqAsc(order.getId())).isEmpty();
    }

    @Test
    @DisplayName("Un reembolso total después de un parcial revierte solo lo que quedaba, y no devuelve dos veces el stock")
    void aFullRefundAfterAPartialReversesWhatIsLeft() throws Exception {
        refund("{\"reason\":\"Sin devolución\",\"lines\":[{\"orderItemId\":" + itemA.getId()
                + ",\"quantity\":1}],\"restock\":false}")
                .andExpect(status().isOk());
        refund("{\"reason\":\"El resto\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("REFUNDED"));

        // A: la unidad sin devolución no vuelve; las otras dos sí. B: vuelve la suya.
        assertThat(stockOf(productA)).isEqualTo(9);
        assertThat(stockOf(productB)).isEqualTo(10);

        JsonNode body = reversalBody(2);
        assertThat(body.get("restock").asBoolean()).isTrue();
        assertThat(body.get("lines")).hasSize(2);
        assertThat(body.get("lines").get(0).get("quantity").asInt()).isEqualTo(2);
        assertThat(body.get("lines").get(0).get("amount").asLong()).isEqualTo(20000);
        assertThat(body.get("lines").get(1).get("amount").asLong()).isEqualTo(5000);
        assertThat(body.get("shipping_amount").asLong()).isEqualTo(3000);
        assertThat(body.get("total").asLong()).isEqualTo(28000);
    }

    @Test
    @DisplayName("Cancelar una orden cobrada revierte la venta entera una sola vez, como CANCELACION")
    void cancellingAPaidOrderReversesTheSaleOnce() throws Exception {
        cancel().andExpect(status().isOk());
        cancel().andExpect(status().isOk());

        assertThat(stockOf(productA)).isEqualTo(10);
        assertThat(stockOf(productB)).isEqualTo(10);
        assertThat(reversalRepository.findByOrderIdOrderBySeqAsc(order.getId())).singleElement()
                .satisfies(r -> assertThat(r.getReason()).isEqualTo(ReversalReason.CANCELACION));
        JsonNode body = reversalBody(1);
        assertThat(body.get("reason").asString()).isEqualTo("CANCELACION");
        assertThat(body.get("total").asLong()).isEqualTo(38000);
    }

    @Test
    @DisplayName("Una venta que no salió al POS no recibe reversa; un reembolso solo por monto tampoco, y lo anota")
    void nothingIsQueuedWithoutASaleOrWithoutGoods() throws Exception {
        refund("{\"reason\":\"Ajuste de precio\",\"amount\":1000}").andExpect(status().isOk());
        assertThat(reversalRows()).isEmpty();
        assertThat(historyRepository.findAll()).anyMatch(h -> h.getOrder().getId().equals(order.getId())
                && h.getNotes() != null && h.getNotes().contains("no se informa al POS"));

        Order skipped = order(OutboxStatus.SKIPPED);
        cancel(skipped).andExpect(status().isOk());
        assertThat(reversalRepository.findByOrderIdOrderBySeqAsc(skipped.getId())).hasSize(1);
        assertThat(outboxRepository.findByOrderIdAndType(skipped.getId(), OutboxType.POS_REVERSAL)).isEmpty();
    }

    @Test
    @DisplayName("El outbox manda la reversa solo con la venta entregada, con su clave y el cuerpo fijado")
    void theHandlerWaitsForTheSale() throws Exception {
        refund("{\"reason\":\"x\",\"lines\":[{\"orderItemId\":" + itemA.getId() + ",\"quantity\":1}],\"restock\":true}")
                .andExpect(status().isOk());
        OutboxMessage row = reversalRows().get(0);
        String saleKey = PosOrderPayloadMapper.idempotencyKey(order.getOrderNumber(), connection.getCompanyId());

        PosClient client = mock(PosClient.class);
        when(client.reverseSale(any(), eq(saleKey), eq(saleKey + ":R1"), eq(row.getPayload())))
                .thenReturn(PosDelivery.sent(Map.of("success", true)));
        PosReversalOutboxHandler handler = new PosReversalOutboxHandler(client, outboxRepository, connectionRepository,
                posPolicy);

        OutboxMessage sale = outboxRepository.findByStoreIdAndDedupKey(store.getId(),
                OutboxService.posOrderDedupKey(saleKey)).orElseThrow();
        sale.setStatus(OutboxStatus.PENDING);
        outboxRepository.saveAndFlush(sale);
        assertThat(handler.handle(row).outcome()).isEqualTo(OutboxResult.Outcome.RETRYABLE);
        verify(client, never()).reverseSale(any(), any(), any(), any());

        sale.setStatus(OutboxStatus.SENT);
        outboxRepository.saveAndFlush(sale);
        assertThat(handler.handle(row).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);

        // Una respuesta perdida no queda incierta: la v2 deduplica por clave.
        when(client.reverseSale(any(), any(), any(), any())).thenReturn(PosDelivery.uncertain("timeout"));
        assertThat(handler.handle(row).outcome()).isEqualTo(OutboxResult.Outcome.RETRYABLE);
        when(client.reverseSale(any(), any(), any(), any())).thenReturn(PosDelivery.rejected("HTTP 422", "VALIDATION"));
        assertThat(handler.handle(row).outcome()).isEqualTo(OutboxResult.Outcome.PERMANENT);

        sale.setStatus(OutboxStatus.SKIPPED);
        outboxRepository.saveAndFlush(sale);
        assertThat(handler.handle(row).outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
    }

    @Test
    @DisplayName("F6: una venta que el POS rechazó no congela el stock, no recibe reversa y no se reenvía si ya hubo devoluciones")
    void aSaleRejectedByThePosNeitherFreezesStockNorIsReversed() throws Exception {
        List<Long> products = List.of(productA.getId(), productB.getId());
        Order rejected = order(OutboxStatus.FAILED);
        OutboxMessage sale = saleOf(rejected);

        // Fallida sin código (incierta): el POS pudo haberla registrado, congela como antes.
        assertThat(outboxRepository.findProductsWithUnregisteredSales(connection.getCompanyId(), products))
                .containsExactlyInAnyOrderElementsOf(products);
        // IDEMPOTENCY_CONFLICT: el POS tiene algo con esa clave, también congela.
        sale.setPosRejectionCode(OutboxMessage.IDEMPOTENCY_CONFLICT);
        outboxRepository.saveAndFlush(sale);
        assertThat(outboxRepository.findProductsWithUnregisteredSales(connection.getCompanyId(), products))
                .containsExactlyInAnyOrderElementsOf(products);
        // Rechazada por falta de stock: el POS no la tiene, el stock del POS vuelve a aplicarse.
        sale.setPosRejectionCode("OUT_OF_STOCK");
        outboxRepository.saveAndFlush(sale);
        assertThat(sale.isRejectedByPos()).isTrue();
        assertThat(outboxRepository.findProductsWithUnregisteredSales(connection.getCompanyId(), products)).isEmpty();

        // Devolver una venta rechazada no encola reversa: no hay nada que deshacer en el POS.
        cancel(rejected).andExpect(status().isOk());
        assertThat(reversalRepository.findByOrderIdOrderBySeqAsc(rejected.getId())).hasSize(1);
        assertThat(outboxRepository.findByOrderIdAndType(rejected.getId(), OutboxType.POS_REVERSAL)).isEmpty();

        // Con devoluciones registradas, el panel no la reenvía: el POS la registraría entera.
        mockMvc.perform(post("/api/admin/outbox/" + sale.getId() + "/retry")
                        .header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"note\":\"repuse stock\",\"posChecked\":true}"))
                .andExpect(status().isBadRequest());

        // Sin devoluciones sí, y al volver a la cola deja de estar rechazada.
        Order other = order(OutboxStatus.FAILED);
        OutboxMessage otherSale = saleOf(other);
        otherSale.setPosRejectionCode("OUT_OF_STOCK");
        otherSale.setLastError("Rechazado: HTTP 422 OUT_OF_STOCK: sin stock");
        outboxRepository.saveAndFlush(otherSale);
        mockMvc.perform(post("/api/admin/outbox/" + otherSale.getId() + "/retry")
                        .header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"note\":\"repuse stock\",\"posChecked\":false}"))
                .andExpect(status().isNoContent());
        entityManager.clear();
        OutboxMessage requeued = outboxRepository.findById(otherSale.getId()).orElseThrow();
        assertThat(requeued.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(requeued.getPosRejectionCode()).isNull();
    }

    @Test
    @DisplayName("F6: una reversa ya encolada se omite si el POS terminó rechazando la venta, en vez de esperarla siempre")
    void aQueuedReversalIsSkippedOnceTheSaleIsRejected() throws Exception {
        refund("{\"reason\":\"x\",\"lines\":[{\"orderItemId\":" + itemA.getId() + ",\"quantity\":1}],\"restock\":true}")
                .andExpect(status().isOk());
        OutboxMessage row = reversalRows().get(0);
        OutboxMessage sale = saleOf(order);
        sale.setStatus(OutboxStatus.FAILED);
        sale.setPosRejectionCode("OUT_OF_STOCK");
        outboxRepository.saveAndFlush(sale);

        PosClient client = mock(PosClient.class);
        PosReversalOutboxHandler handler = new PosReversalOutboxHandler(client, outboxRepository, connectionRepository,
                posPolicy);

        assertThat(handler.handle(row).outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
        verify(client, never()).reverseSale(any(), any(), any(), any());
    }

    private OutboxMessage saleOf(Order target) {
        String key = PosOrderPayloadMapper.idempotencyKey(target.getOrderNumber(), connection.getCompanyId());
        return outboxRepository.findByStoreIdAndDedupKey(store.getId(), OutboxService.posOrderDedupKey(key))
                .orElseThrow();
    }

    private ResultActions refund(String body) throws Exception {
        return mockMvc.perform(post("/api/admin/orders/" + order.getId() + "/refund/external")
                .header("Host", hostHeader(store))
                .header("Authorization", "Bearer " + token)
                .contentType("application/json")
                .content(body));
    }

    private ResultActions cancel() throws Exception {
        return cancel(order);
    }

    private ResultActions cancel(Order target) throws Exception {
        return mockMvc.perform(post("/api/admin/orders/" + target.getId() + "/cancel")
                .header("Host", hostHeader(store))
                .header("Authorization", "Bearer " + token));
    }

    private List<OutboxMessage> reversalRows() {
        return outboxRepository.findByOrderIdAndType(order.getId(), OutboxType.POS_REVERSAL).stream()
                .sorted((a, b) -> a.getId().compareTo(b.getId())).toList();
    }

    private JsonNode reversalBody(int seq) {
        OutboxMessage row = reversalRows().stream()
                .filter(m -> m.getDedupKey().endsWith(":R" + seq)).findFirst().orElseThrow();
        assertThat(row.getCompanyId()).isEqualTo(connection.getCompanyId());
        assertThat(row.getStatus()).isEqualTo(OutboxStatus.PENDING);
        return JSON.readTree(row.getPayload());
    }

    private int stockOf(Product product) {
        entityManager.flush();
        entityManager.clear();
        return productRepository.findById(product.getId()).orElseThrow().getStock();
    }

    private void setStock(Product product, int stock) {
        Product p = productRepository.findById(product.getId()).orElseThrow();
        p.setStock(stock);
        productRepository.saveAndFlush(p);
    }

    private PosConnection connection(Store store) {
        PosConnection c = new PosConnection();
        c.setStore(store);
        c.setCompanyName("Empresa POS");
        c.setCompanyId(nextSeq());
        c.setApiUrl("https://pos.test.local/api");
        c.setActive(true);
        return PosSigning.installKeys(keyRepository, connectionRepository.save(c));
    }

    private Long mapping(Product product) {
        ProductSyncMapping mapping = new ProductSyncMapping();
        mapping.setProduct(product);
        mapping.setExternalId(nextSeq());
        mapping.setExternalSku(product.getSku());
        mapping.setCompanyId(connection.getCompanyId());
        mapping.setSyncStatus(SyncStatus.ACTIVE);
        mapping.setSyncDirection(SyncDirection.FROM_POS);
        mapping.setSyncPrice(true);
        mapping.setSyncStock(true);
        mapping.setSyncName(true);
        mapping.setSyncDescription(false);
        return mappingRepository.save(mapping).getExternalId();
    }

    private Order order(OutboxStatus saleStatus) {
        Order o = new Order();
        o.setStore(store);
        o.setOrderNumber("UVO-REV-" + nextSeq());
        o.setCustomerEmail("comprador@test.local");
        o.setCustomerFirstName("Test");
        o.setCustomerLastName("Comprador");
        o.setSubtotal(new BigDecimal("35000"));
        o.setDiscountAmount(BigDecimal.ZERO);
        o.setShippingCost(new BigDecimal("3000"));
        o.setTaxAmount(new BigDecimal("5588"));
        o.setTaxIncluded(true);
        o.setTotal(new BigDecimal("38000"));
        o.setStatus(OrderStatus.PROCESSING);
        o.setPaymentStatus(PaymentStatus.PAID);
        o.setPaymentMethod(PaymentMethodType.MANUAL);
        o.setFulfillmentStatus(FulfillmentStatus.UNFULFILLED);
        o.setStockApplied(true);
        List<OrderItem> items = new ArrayList<>();
        items.add(item(o, productA, 3, "4790"));
        items.add(item(o, productB, 1, "798"));
        o.setItems(items);
        Order saved = orderRepository.saveAndFlush(o);

        String key = PosOrderPayloadMapper.idempotencyKey(saved.getOrderNumber(), connection.getCompanyId());
        outboxRepository.save(OutboxMessage.builder()
                .order(saved)
                .store(store)
                .type(OutboxType.POS_ORDER)
                .companyId(connection.getCompanyId())
                .dedupKey(OutboxService.posOrderDedupKey(key))
                .status(saleStatus)
                .attempts(1)
                .nextAttemptAt(Instant.now())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build());
        return saved;
    }

    private static OrderItem item(Order order, Product product, int quantity, String tax) {
        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setProduct(product);
        item.setProductName(product.getName());
        item.setProductSku(product.getSku());
        item.setQuantity(quantity);
        item.setPrice(product.getPrice());
        item.setSubtotal(product.getPrice().multiply(BigDecimal.valueOf(quantity)));
        item.setDiscountAmount(BigDecimal.ZERO);
        item.setTaxAmount(new BigDecimal(tax));
        item.setStockApplied(true);
        return item;
    }
}
