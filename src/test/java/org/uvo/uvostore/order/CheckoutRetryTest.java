package org.uvo.uvostore.order;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.order.Coupon;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.enums.CouponType;
import org.uvo.uvostore.entity.order.enums.OrderStatus;
import org.uvo.uvostore.entity.order.enums.PaymentMethodType;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.shipping.ShippingMethod;
import org.uvo.uvostore.entity.shipping.ShippingRate;
import org.uvo.uvostore.entity.shipping.ShippingZone;
import org.uvo.uvostore.entity.shipping.enums.RateType;
import org.uvo.uvostore.entity.shipping.enums.ShippingMethodType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.CouponRepository;
import org.uvo.uvostore.repository.CouponUsageRepository;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.repository.ShippingMethodRepository;
import org.uvo.uvostore.repository.ShippingRateRepository;
import org.uvo.uvostore.repository.ShippingZoneRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F15. Reintentar el pago no crea otra orden ni deja al cliente fuera.
 *
 * <p>El frontend crea la orden y solo después llama a la pasarela, así que un fallo al abrir la sesión de
 * pago deja una orden PENDING y el carrito intacto. Lo que pasaba en el siguiente clic:
 *
 * <ul>
 *   <li><b>Sin cupón</b>: otra orden pendiente, y otra más por cada intento.</li>
 *   <li><b>Con cupón</b>: nada — un 400. La reserva que hizo el primer intento agotaba el límite por
 *       cliente, así que el comprador se quedaba sin poder usar su descuento. Esta es la mitad grave, y
 *       el hallazgo la pone como secundaria.</li>
 * </ul>
 *
 * <p>Y esas órdenes no las miraba nadie: la conciliación de pagos exige id de pasarela, y a las que se
 * quedan por el camino les falta justamente eso.
 */
class CheckoutRetryTest extends IntegrationTestSupport {

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private CouponRepository couponRepository;
    @Autowired
    private CouponUsageRepository couponUsageRepository;
    @Autowired
    private OutboxMessageRepository outboxRepository;
    @Autowired
    private ShippingZoneRepository zoneRepository;
    @Autowired
    private ShippingMethodRepository methodRepository;
    @Autowired
    private ShippingRateRepository rateRepository;

    @Test
    @DisplayName("Con cupón, el reintento devuelve la MISMA orden en vez de un 400")
    void aRetryWithACouponReusesTheSameOrder() throws Exception {
        Store store = createStore("retry-coupon");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));
        Coupon coupon = onePerCustomerCoupon(store);

        long firstId = orderIdOf(checkout(store, product, coupon.getCode(), 1));
        long ordersAfterFirst = orderRepository.count();

        long secondId = orderIdOf(checkout(store, product, coupon.getCode(), 1));

        assertThat(secondId).as("es el mismo pedido, no uno nuevo").isEqualTo(firstId);
        assertThat(orderRepository.count()).isEqualTo(ordersAfterFirst);
    }

    @Test
    @DisplayName("Y la reserva del cupón no se duplica ni se vuelve a reclamar")
    void theCouponReservationIsNotClaimedTwice() throws Exception {
        Store store = createStore("retry-reserve");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));
        Coupon coupon = onePerCustomerCoupon(store);

        checkout(store, product, coupon.getCode(), 1);
        checkout(store, product, coupon.getCode(), 1);
        checkout(store, product, coupon.getCode(), 1);

        assertThat(couponRepository.findById(coupon.getId()).orElseThrow().getTimesUsed())
                .as("times_used no puede subir por reintentar")
                .isEqualTo(1);
        assertThat(couponUsageRepository.findByCouponId(coupon.getId()))
                .as("una sola fila de uso")
                .hasSize(1);
    }

    @Test
    @DisplayName("Sin cupón, tampoco quedan dos órdenes pendientes")
    void aRetryWithoutACouponDoesNotLeaveTwoOrders() throws Exception {
        Store store = createStore("retry-nocoupon");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));

        long firstId = orderIdOf(checkout(store, product, null, 1));
        long secondId = orderIdOf(checkout(store, product, null, 1));

        assertThat(secondId).isEqualTo(firstId);
    }

    @Test
    @DisplayName("Cambiar el carrito sí es una compra nueva")
    void changingTheCartCreatesANewOrder() throws Exception {
        // La condición que hace esto seguro: si el carrito no es el mismo, no es el mismo pedido.
        Store store = createStore("retry-changed");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));

        long firstId = orderIdOf(checkout(store, product, null, 1));
        long secondId = orderIdOf(checkout(store, product, null, 2));

        assertThat(secondId).isNotEqualTo(firstId);
    }

    // --- Etapa 5 por rubro: volver de la pasarela y corregir los datos -------------------------------

    @Test
    @DisplayName("Corregir la dirección en el reintento corrige la orden que se paga, sin perder el cupón")
    void aCorrectedAddressReachesTheReusedOrder() throws Exception {
        Store store = createStore("retry-address");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));
        Coupon coupon = onePerCustomerCoupon(store);

        long firstId = orderIdOf(checkout(store, product, coupon.getCode(), 1));
        long secondId = orderIdOf(checkout(store, body(product, coupon.getCode(), 1, "Calle Corregida 742", "Santiago", "null")
                .replace("\"firstName\":\"A\"", "\"firstName\":\"Ana\"")
                .replace("\"phone\":\"+56911111111\"", "\"phone\":\"+56922222222\"")
                .replace("\"paymentMethod\"", "\"customerNotes\": \"Tocar el timbre\", \"paymentMethod\"")));

        assertThat(secondId).as("es el mismo pedido: si fuera otro, el cupón ya estaría gastado").isEqualTo(firstId);
        Order order = orderRepository.findById(firstId).orElseThrow();
        assertThat(order.getShippingAddress().getAddressLine1()).isEqualTo("Calle Corregida 742");
        assertThat(order.getBillingAddress().getAddressLine1()).isEqualTo("Calle Corregida 742");
        assertThat(order.getShippingAddress().getPhone()).isEqualTo("+56922222222");
        assertThat(order.getCustomerFirstName()).isEqualTo("Ana");
        assertThat(order.getCustomerPhone()).isEqualTo("+56922222222");
        assertThat(order.getCustomerNotes()).isEqualTo("Tocar el timbre");
        assertThat(order.getCouponCode()).isEqualTo(coupon.getCode());
    }

    @Test
    @DisplayName("Otra comuna u otro envío son un pedido nuevo, y el anterior se cancela")
    void anotherCommuneOrMethodReplacesTheOrder() throws Exception {
        Store store = createStore("retry-delivery");
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));
        ShippingZone zone = zone(store);
        ShippingMethod delivery = method(zone, "Despacho", ShippingMethodType.COURIER);
        ShippingMethod pickup = method(zone, "Retiro", ShippingMethodType.PICKUP);

        long delivered = orderIdOf(checkout(store, body(product, null, 1, "Calle 1", "Santiago", "" + delivery.getId())));
        assertThat(orderIdOf(checkout(store, body(product, null, 1, "Calle 1", "Santiago", "" + delivery.getId()))))
                .as("mismo envío y misma comuna: el mismo pedido").isEqualTo(delivered);
        long pickedUp = orderIdOf(checkout(store, body(product, null, 1, "Calle 1", "Santiago", "" + pickup.getId())));
        long otherCommune = orderIdOf(checkout(store, body(product, null, 1, "Calle 1", "Providencia", "" + pickup.getId())));

        assertThat(List.of(delivered, pickedUp, otherCommune)).doesNotHaveDuplicates();
        for (long replaced : List.of(delivered, pickedUp)) {
            Order order = orderRepository.findById(replaced).orElseThrow();
            assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(order.getStatusHistory()).anyMatch(h -> "Reemplazada por una orden con otra entrega".equals(h.getNotes()));
        }
        Order last = orderRepository.findById(otherCommune).orElseThrow();
        assertThat(last.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(last.getShippingCommune()).isEqualTo("Providencia");
        assertThat(last.isPickup()).isTrue();
    }

    @Test
    @DisplayName("Si la orden anterior abrió un pago, cambiar de envío crea otra sin cancelarla: podría estar pagándose")
    void anOrderWithAnOpenPaymentIsNotCancelled() throws Exception {
        Store store = createStore("retry-open");
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));
        ShippingZone zone = zone(store);
        ShippingMethod delivery = method(zone, "Despacho", ShippingMethodType.COURIER);
        ShippingMethod pickup = method(zone, "Retiro", ShippingMethodType.PICKUP);
        long first = orderIdOf(checkout(store, body(product, null, 1, "Calle 1", "Santiago", "" + delivery.getId())));
        Order open = orderRepository.findById(first).orElseThrow();
        open.setPaymentId("token-abierto-" + nextSeq());
        orderRepository.save(open);

        long second = orderIdOf(checkout(store, body(product, null, 1, "Calle 1", "Santiago", "" + pickup.getId())));

        assertThat(second).isNotEqualTo(first);
        assertThat(orderRepository.findById(first).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    // --- Cambiar de medio de pago --------------------------------------------------------------------

    // Antes se devolvía la orden de Webpay tal cual: el panel decía Webpay, se cancelaba a las 24 h en vez de en el plazo de la
    // transferencia, y al comprador no le llegaban los datos del banco.
    @Test
    @DisplayName("Volver de Webpay y pagar por transferencia es otra orden, con su medio, su correo y el mismo cupón")
    void anotherPaymentMethodIsAnotherOrder() throws Exception {
        Store store = createStore("retry-transfer");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));
        Coupon coupon = onePerCustomerCoupon(store);

        long webpay = orderIdOf(checkoutWith(store, product, coupon.getCode(), 1, "webpay"));
        openPayment(webpay);
        long transfer = orderIdOf(checkoutWith(store, product, coupon.getCode(), 1, "manual"));

        assertThat(transfer).isNotEqualTo(webpay);
        Order second = orderRepository.findById(transfer).orElseThrow();
        assertThat(second.getPaymentMethod()).isEqualTo(PaymentMethodType.MANUAL);
        assertThat(second.getDiscountAmount()).as("cambiar de medio no le quita el descuento").isEqualByComparingTo("1000");
        assertThat(placedEmails(transfer)).as("el correo con los datos del banco").isEqualTo(1);
        Order first = orderRepository.findById(webpay).orElseThrow();
        assertThat(first.getPaymentMethod()).isEqualTo(PaymentMethodType.WEBPAY);
        assertThat(first.getStatus()).as("su sesión sigue abierta: podría estar pagándose").isEqualTo(OrderStatus.PENDING);

        assertThat(orderIdOf(checkoutWith(store, product, coupon.getCode(), 1, "webpay")))
                .as("si vuelve a Webpay, la orden que ya tenía").isEqualTo(webpay);
        assertThat(orderIdOf(checkoutWith(store, product, coupon.getCode(), 1, "manual"))).isEqualTo(transfer);
    }

    @Test
    @DisplayName("El cupón se conserva solo para la misma compra: en otra, el límite por cliente sigue valiendo")
    void keepingTheCouponDoesNotLiftItsLimit() throws Exception {
        Store store = createStore("retry-limit");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));
        Coupon coupon = onePerCustomerCoupon(store);
        openPayment(orderIdOf(checkoutWith(store, product, coupon.getCode(), 1, "webpay")));
        checkoutWith(store, product, coupon.getCode(), 1, "manual");

        mockMvc.perform(post("/api/v1/checkout")
                        .header("Host", hostHeader(store))
                        .contentType("application/json")
                        .content(body(product, coupon.getCode(), 2, "Calle 1", "Santiago", "null")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Si la pasarela nunca abrió el pago, la orden anterior se cancela")
    void anUnopenedPaymentIsCancelledWhenTheMethodChanges() throws Exception {
        Store store = createStore("retry-unopened");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));

        long webpay = orderIdOf(checkoutWith(store, product, null, 1, "webpay"));
        long mercadoPago = orderIdOf(checkoutWith(store, product, null, 1, "mercadopago"));

        assertThat(mercadoPago).isNotEqualTo(webpay);
        assertThat(orderRepository.findById(mercadoPago).orElseThrow().getPaymentMethod()).isEqualTo(PaymentMethodType.MERCADOPAGO);
        Order replaced = orderRepository.findById(webpay).orElseThrow();
        assertThat(replaced.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(replaced.getStatusHistory())
                .anyMatch(h -> "Reemplazada por una orden con otro medio de pago".equals(h.getNotes()));
    }

    @Test
    @DisplayName("Una orden por transferencia no se cancela al cambiar de medio: el comprador pudo haber transferido")
    void aTransferOrderSurvivesTheChange() throws Exception {
        Store store = createStore("retry-transferred");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));

        long transfer = orderIdOf(checkoutWith(store, product, null, 1, "manual"));
        long webpay = orderIdOf(checkoutWith(store, product, null, 1, "webpay"));

        assertThat(webpay).isNotEqualTo(transfer);
        assertThat(orderRepository.findById(webpay).orElseThrow().getPaymentMethod()).isEqualTo(PaymentMethodType.WEBPAY);
        assertThat(orderRepository.findById(transfer).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    // --- fixtures ----------------------------------------------------------------------------------

    /** Como si la pasarela ya hubiera abierto la sesión de pago de la orden. */
    private void openPayment(long orderId) {
        Order order = orderRepository.findById(orderId).orElseThrow();
        order.setPaymentId("token-abierto-" + nextSeq());
        orderRepository.save(order);
    }

    private long placedEmails(long orderId) {
        return outboxRepository.findAll().stream()
                .filter(m -> m.getType() == OutboxType.ORDER_PLACED_EMAIL)
                .filter(m -> m.getOrder() != null && m.getOrder().getId().equals(orderId))
                .count();
    }

    private String checkoutWith(Store store, Product product, String couponCode, int quantity, String paymentMethod) throws Exception {
        return checkout(store, body(product, couponCode, quantity, "Calle 1", "Santiago", "null")
                .replace("\"paymentMethod\": \"manual\"", "\"paymentMethod\": \"" + paymentMethod + "\""));
    }

    private ShippingZone zone(Store store) {
        ShippingZone zone = new ShippingZone();
        zone.setStore(store);
        zone.setName("RM");
        zone.setRegions(List.of("RM"));
        zone.setActive(true);
        return zoneRepository.save(zone);
    }

    private ShippingMethod method(ShippingZone zone, String name, ShippingMethodType type) {
        ShippingMethod method = new ShippingMethod();
        method.setStore(zone.getStore());
        method.setName(name);
        method.setCode("metodo-" + nextSeq());
        method.setType(type);
        method.setActive(true);
        method = methodRepository.save(method);
        ShippingRate rate = new ShippingRate();
        rate.setStore(zone.getStore());
        rate.setZone(zone);
        rate.setMethod(method);
        rate.setName("Tarifa");
        rate.setRateType(RateType.FREE);
        rate.setActive(true);
        rateRepository.save(rate);
        return method;
    }

    private long orderIdOf(String response) throws Exception {
        return objectMapper.readTree(response).get("orderId").asLong();
    }

    private String checkout(Store store, Product product, String couponCode, int quantity) throws Exception {
        return checkout(store, body(product, couponCode, quantity, "Calle 1", "Santiago", "null"));
    }

    private String body(Product product, String couponCode, int quantity, String address, String commune, String methodId) {
        String coupon = couponCode == null ? "" : "\"couponCode\": \"%s\",".formatted(couponCode);
        return """
                {
                  "customer": {"email":"reintento@test.local","firstName":"A","lastName":"B","phone":"+56911111111"},
                  "shippingAddress": {"addressLine1":"%s","city":"Santiago","state":"RM","postalCode":"8320000","country":"CL"},
                  "region": "RM", "commune": "%s", "shippingMethodId": %s,
                  "items": [{"id":%d,"type":"product","quantity":%d}],
                  %s
                  "paymentMethod": "manual"
                }
                """.formatted(address, commune, methodId, product.getId(), quantity, coupon);
    }

    private String checkout(Store store, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/checkout")
                        .header("Host", hostHeader(store))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private Coupon onePerCustomerCoupon(Store store) {
        Coupon coupon = new Coupon();
        coupon.setStore(store);
        coupon.setCode("REINTENTO-" + nextSeq());
        coupon.setName("Cupón de un uso por cliente");
        coupon.setType(CouponType.FIXED);
        coupon.setValue(BigDecimal.valueOf(1000));
        coupon.setUsageLimitPerCustomer(1);
        coupon.setActive(true);
        return couponRepository.save(coupon);
    }
}
