package org.uvo.uvostore.order;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.OrderItem;
import org.uvo.uvostore.entity.order.enums.FulfillmentStatus;
import org.uvo.uvostore.entity.order.enums.OrderStatus;
import org.uvo.uvostore.entity.order.enums.PaymentStatus;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.tenant.enums.StoreStatus;
import org.uvo.uvostore.repository.CategoryRepository;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.service.order.OrderStatusService;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * F6. Tantos pagos a la vez como conexiones tiene el pool descuentan su stock igual.
 *
 * <p>El descuento ({@code StockDecrementListener}) corría en el callback {@code AFTER_COMMIT} con una transacción
 * nueva, mientras la del pago todavía retenía su conexión (Spring deja a Hibernate en
 * {@code DELAYED_ACQUISITION_AND_HOLD}). Cada hilo retenía una conexión y pedía otra: con el pool lleno de pagos,
 * todos esperaban hasta el timeout y el stock no se descontaba. La prueba de carga lo vio con 16 pagos y un pool de
 * 10; aquí, 3 pagos y un pool de 3, que esperan a haber tomado los tres su conexión antes de confirmar.
 *
 * <p>Transacciones confirmadas de verdad, como {@code ConcurrentPaymentConfirmationTest}: con el rollback de
 * {@code IntegrationTestSupport} el {@code AFTER_COMMIT} no corre.
 */
@SpringBootTest(properties = {
        "spring.datasource.hikari.maximum-pool-size=3",
        "spring.datasource.hikari.minimum-idle=0",
        "spring.datasource.hikari.connection-timeout=3000"
})
class PaymentStockConnectionPoolTest {

    private static final int PAYMENTS = 3;

    @Autowired
    private OrderStatusService orderStatusService;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private StoreRepository storeRepository;
    @Autowired
    private CategoryRepository categoryRepository;
    @Autowired
    private ProductRepository productRepository;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private JdbcTemplate jdbc;

    private Store store;
    private Product product;

    @AfterEach
    void cleanUp() {
        if (store != null) {
            // Los ítems, el historial y el outbox caen en cascada con las órdenes.
            jdbc.update("DELETE FROM orders WHERE store_id = ?", store.getId());
            jdbc.update("DELETE FROM products WHERE store_id = ?", store.getId());
            jdbc.update("DELETE FROM categories WHERE store_id = ?", store.getId());
            jdbc.update("DELETE FROM stores WHERE id = ?", store.getId());
        }
    }

    @Test
    @DisplayName("Con el pool lleno de pagos confirmándose, todos descuentan su stock")
    void paymentsThatFillThePoolStillDecrementStock() throws Exception {
        List<Long> orderIds = new ArrayList<>();
        for (int i = 0; i < PAYMENTS; i++) {
            orderIds.add(pendingOrder(i).getId());
        }
        CountDownLatch allHoldingAConnection = new CountDownLatch(PAYMENTS);
        ConcurrentLinkedQueue<Throwable> failures = new ConcurrentLinkedQueue<>();

        ExecutorService executor = Executors.newFixedThreadPool(PAYMENTS);
        try {
            for (Long orderId : orderIds) {
                executor.submit(() -> {
                    try {
                        transactionTemplate.executeWithoutResult(status -> {
                            // Leer la orden toma la conexión; después se espera a que los otros tengan la suya.
                            Order loaded = orderRepository.findById(orderId).orElseThrow();
                            allHoldingAConnection.countDown();
                            await(allHoldingAConnection);
                            orderStatusService.markPaid(orderId, "pago-pool-" + orderId, loaded.getTotal());
                        });
                    } catch (Throwable e) {
                        failures.add(e);
                    }
                });
            }
        } finally {
            executor.shutdown();
            assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).as("los pagos deben terminar").isTrue();
        }

        assertThat(failures).isEmpty();
        for (Long orderId : orderIds) {
            Order order = orderRepository.findById(orderId).orElseThrow();
            assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
            assertThat(order.isStockApplied()).as("stock descontado de la orden %s", orderId).isTrue();
        }
        assertThat(productRepository.findById(product.getId()).orElseThrow().getStock()).isEqualTo(20 - PAYMENTS);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private Order pendingOrder(int index) {
        long seq = System.nanoTime();
        if (store == null) {
            store = storeRepository.save(Store.builder()
                    .name("Pool de pagos").slug("pool-pay-" + seq).status(StoreStatus.ACTIVE).build());
            Category category = categoryRepository.save(Category.builder()
                    .store(store).name("Pool " + seq).slug("pool-pay-cat-" + seq).active(true).build());
            product = productRepository.save(Product.builder()
                    .store(store).category(category)
                    .name("Artículo " + seq).slug("pool-pay-prod-" + seq).sku("POOLPAY-" + seq)
                    .productType(ProductType.SIMPLE)
                    .price(BigDecimal.valueOf(1000))
                    .stock(20).manageStock(true).active(true)
                    .build());
        }

        Order order = new Order();
        order.setStore(store);
        order.setOrderNumber("ORD-POOLPAY-" + seq + "-" + index);
        order.setCustomerEmail("comprador@test.local");
        order.setCustomerFirstName("Test");
        order.setCustomerLastName("Comprador");
        order.setSubtotal(BigDecimal.valueOf(1000));
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setShippingCost(BigDecimal.ZERO);
        order.setTaxAmount(BigDecimal.ZERO);
        order.setTotal(BigDecimal.valueOf(1000));
        order.setStatus(OrderStatus.PENDING);
        order.setPaymentStatus(PaymentStatus.PENDING);
        order.setFulfillmentStatus(FulfillmentStatus.UNFULFILLED);

        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setProduct(product);
        item.setProductName(product.getName());
        item.setProductSku(product.getSku());
        item.setQuantity(1);
        item.setPrice(product.getPrice());
        item.setSubtotal(product.getPrice());
        item.setTaxAmount(BigDecimal.ZERO);
        List<OrderItem> items = new ArrayList<>();
        items.add(item);
        order.setItems(items);
        return orderRepository.save(order);
    }
}
