package org.uvo.uvostore.order;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.settings.Setting;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.PermissionRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.RoleRepository;
import org.uvo.uvostore.repository.SettingRepository;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.repository.UserRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.order.CartLineCommand;
import org.uvo.uvostore.service.order.CheckoutAddressCommand;
import org.uvo.uvostore.service.order.CheckoutCommand;
import org.uvo.uvostore.service.order.CheckoutService;
import org.uvo.uvostore.service.order.OrderConfirmation;
import org.uvo.uvostore.support.CommittedFixtures;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Etapa 5 por rubro. El reintento del checkout guarda la dirección corregida en la orden pendiente, y guardar una orden escribe
 * todas sus columnas. Si la pasarela confirma el pago entre que el reintento la lee y la guarda, sin bloquearla y releerla la
 * orden pagada volvería a quedar pendiente: se cobró y nadie la despacharía.
 *
 * <p>Con commits de verdad, como {@link StockConcurrencyTest}: en la transacción que se deshace de
 * {@code IntegrationTestSupport} los dos hilos no se verían.
 */
@SpringBootTest
class CheckoutRetryRaceTest {

    @Autowired
    private CheckoutService checkoutService;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StoreRepository storeRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private PermissionRepository permissionRepository;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private ProductRepository productRepository;
    @Autowired
    private SettingRepository settingRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private Store store;

    @AfterEach
    void cleanUp() {
        if (store != null) {
            jdbc.update("DELETE FROM orders WHERE store_id = ?", store.getId());
            jdbc.update("DELETE FROM customers WHERE store_id = ?", store.getId());
            fixtures().purgeStore(store.getId());
        }
    }

    @Test
    @DisplayName("Un pago confirmado durante el reintento no vuelve a quedar pendiente")
    void aPaymentConfirmedDuringTheRetryIsNotOverwritten() throws Exception {
        store = fixtures().store("retry-race");
        Setting off = new Setting();
        off.setStore(store);
        off.setSettingKey("shipping_enabled");
        off.setValue("false");
        settingRepository.save(off);
        Product product = productRepository.save(Product.builder().store(store).name("Producto").slug("carrera")
                .sku("CARRERA-" + store.getId()).productType(ProductType.SIMPLE).price(BigDecimal.valueOf(10000)).stock(10)
                .manageStock(true).active(true).build());
        OrderConfirmation first = checkout(product, "Calle 1");

        TransactionTemplate payment = new TransactionTemplate(transactionManager);
        CompletableFuture<OrderConfirmation> retry = payment.execute(status -> {
            // La pasarela confirma: la fila queda tomada hasta el commit, como en OrderStatusServiceImpl.
            jdbc.update("UPDATE orders SET payment_status = 'PAID', status = 'PROCESSING' WHERE id = ?", first.orderId());
            CompletableFuture<OrderConfirmation> running = CompletableFuture.supplyAsync(() -> checkout(product, "Calle 2"));
            waitUntilBlocked(running);
            return running;
        });
        OrderConfirmation second = retry.get(20, TimeUnit.SECONDS);

        Map<String, Object> paid = jdbc.queryForMap(
                "SELECT status, payment_status, shipping_address::text LIKE '%Calle 1%' AS kept FROM orders WHERE id = ?",
                first.orderId());
        assertThat(paid).containsEntry("payment_status", "PAID").containsEntry("status", "PROCESSING")
                .containsEntry("kept", true);
        assertThat(second.orderId()).as("la pagada ya no es un reintento: la compra nueva es otra orden")
                .isNotEqualTo(first.orderId());
    }

    /** Hasta que el reintento espera la fila de la orden. Si no llega a esperarla, la prueba sigue y lo muestra el resultado. */
    private void waitUntilBlocked(CompletableFuture<?> running) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!running.isDone() && System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                    + "AND wait_event_type = 'Lock' AND pg_backend_pid() = ANY (pg_blocking_pids(pid))", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private OrderConfirmation checkout(Product product, String address) {
        TenantContext.set(store);
        try {
            return checkoutService.checkout(new CheckoutCommand("carrera@test.local", "Ana", "Rojas", "+56911111111",
                    new CheckoutAddressCommand(address, null, "Santiago", "RM", "8320000", "CL"), "RM", "Santiago",
                    List.of(new CartLineCommand(product.getId(), null, 1)), null, "webpay", null, null, null, null, null));
        } finally {
            TenantContext.clear();
        }
    }

    private CommittedFixtures fixtures() {
        return new CommittedFixtures(transactionManager, jdbc, storeRepository, userRepository, roleRepository,
                permissionRepository, orderRepository, passwordEncoder);
    }
}
