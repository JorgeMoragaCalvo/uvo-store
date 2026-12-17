package org.uvo.uvostore.order;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.shipping.ShippingMethod;
import org.uvo.uvostore.entity.shipping.ShippingRate;
import org.uvo.uvostore.entity.shipping.ShippingZone;
import org.uvo.uvostore.entity.shipping.enums.RateType;
import org.uvo.uvostore.entity.shipping.enums.ShippingMethodType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.ShippingMethodRepository;
import org.uvo.uvostore.repository.ShippingRateRepository;
import org.uvo.uvostore.repository.ShippingZoneRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Etapa 5 por rubro. El comprador elige cómo recibe su pedido.
 *
 * <p>Antes el checkout aplicaba la opción más barata sin decir cuál: con despacho a $3.990 y retiro gratis en la misma zona,
 * que es el ejemplo de la guía de uso, todos los pedidos salían como retiro.
 */
class ShippingChoiceTest extends IntegrationTestSupport {

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private ShippingZoneRepository zoneRepository;
    @Autowired
    private ShippingMethodRepository methodRepository;
    @Autowired
    private ShippingRateRepository rateRepository;

    @Test
    @DisplayName("Sin elegir se aplica el despacho más barato, aunque el retiro sea gratis, y se ofrecen todos")
    void theCheapestDeliveryIsTheDefault() throws Exception {
        Shop shop = shop("choice-default");

        calculate(shop, product(shop, 10000), null)
                .andExpect(jsonPath("$.shippingAvailable").value(true))
                .andExpect(jsonPath("$.shippingCost").value(3990))
                .andExpect(jsonPath("$.shippingMethodId").value(shop.delivery.getId()))
                // Los despachos primero, del más barato al más caro; después, el retiro.
                .andExpect(jsonPath("$.shippingOptions[*].name", contains("Despacho", "Exprés", "Retiro en tienda")))
                .andExpect(jsonPath("$.shippingOptions[*].cost", contains(3990, 7990, 0)))
                .andExpect(jsonPath("$.shippingOptions[*].pickup", contains(false, false, true)))
                .andExpect(jsonPath("$.shippingOptions[0].deliveryTime").value("2-4 días hábiles"))
                // Sin días puestos no se promete ninguno.
                .andExpect(jsonPath("$.shippingOptions[1].deliveryTime").value(nullValue()))
                // Antes un retiro decía siempre «Inmediato».
                .andExpect(jsonPath("$.shippingOptions[2].deliveryTime").value("1 día hábil"))
                .andExpect(jsonPath("$.shippingOptions[2].description").value("Av. Matta 123, de 10 a 18"))
                .andExpect(jsonPath("$.pickupOnlyProductIds", empty()));
    }

    @Test
    @DisplayName("Elegir el retiro baja el total, y la orden, el panel y el seguimiento dicen que es un retiro")
    void choosingPickupIsChargedAndRecorded() throws Exception {
        Shop shop = shop("choice-pickup");
        Product product = product(shop, 10000);

        calculate(shop, product, shop.pickup.getId())
                .andExpect(jsonPath("$.shippingCost").value(0))
                .andExpect(jsonPath("$.total").value(10000))
                .andExpect(jsonPath("$.shippingMethodId").value(shop.pickup.getId()));

        Order order = created(checkout(shop, product, shop.pickup.getId(), 10000));
        assertThat(order.getShippingCost()).isEqualByComparingTo("0");
        assertThat(order.getShippingMethod()).isEqualTo("Retiro en tienda");
        assertThat(order.isPickup()).isTrue();

        String token = loginAdmin(shop.store, createAdmin(shop.store, "choice-pickup"));
        mockMvc.perform(get("/api/admin/orders/" + order.getId())
                        .header("Host", hostHeader(shop.store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shippingMethod").value("Retiro en tienda"))
                .andExpect(jsonPath("$.pickup").value(true));
        track(shop, order)
                .andExpect(jsonPath("$.shippingMethod").value("Retiro en tienda"))
                .andExpect(jsonPath("$.pickup").value(true))
                .andExpect(jsonPath("$.pickupInstructions").value("Av. Matta 123, de 10 a 18"));
    }

    @Test
    @DisplayName("Elegir el despacho más caro cobra ese; el seguimiento no trae instrucciones de retiro")
    void choosingTheExpressDeliveryIsCharged() throws Exception {
        Shop shop = shop("choice-express");
        shop.express.setDescription("Llega mañana");
        methodRepository.save(shop.express);

        Order order = created(checkout(shop, product(shop, 10000), shop.express.getId(), 17990));

        assertThat(order.getShippingCost()).isEqualByComparingTo("7990");
        assertThat(order.getShippingMethodRef().getId()).isEqualTo(shop.express.getId());
        track(shop, order)
                .andExpect(jsonPath("$.shippingMethod").value("Exprés"))
                .andExpect(jsonPath("$.pickup").value(false))
                .andExpect(jsonPath("$.pickupInstructions").value(nullValue()));
    }

    @Test
    @DisplayName("Si el retiro es lo único que hay, se aplica sin elegirlo")
    void pickupIsAppliedWhenItIsTheOnlyOption() throws Exception {
        Shop shop = shop("choice-only-pickup");
        deactivate(shop.delivery);
        deactivate(shop.express);

        calculate(shop, product(shop, 10000), null)
                .andExpect(jsonPath("$.shippingMethodId").value(shop.pickup.getId()))
                .andExpect(jsonPath("$.shippingOptions.length()").value(1));
    }

    @Test
    @DisplayName("Un método con dos tarifas que sirven es una sola opción, con la más barata")
    void aMethodWithTwoRatesIsOfferedOnce() throws Exception {
        Shop shop = shop("choice-two-rates");
        rate(shop.zone, shop.delivery, 2990);

        calculate(shop, product(shop, 10000), null)
                .andExpect(jsonPath("$.shippingOptions.length()").value(3))
                .andExpect(jsonPath("$.shippingOptions[0].methodId").value(shop.delivery.getId()))
                .andExpect(jsonPath("$.shippingOptions[0].cost").value(2990));
    }

    @Test
    @DisplayName("El método elegido se desactivó: el carrito aplica el marcado, y el checkout no lo cambia en silencio")
    void aChosenMethodThatIsGoneIsNotReplacedSilently() throws Exception {
        Shop shop = shop("choice-gone");
        Product product = product(shop, 10000);
        // Un despacho gratis: el total es el mismo con él y con el retiro, así que expectedTotal no distingue el cambio.
        rate(shop.zone, shop.express, 0);
        deactivate(shop.pickup);

        calculate(shop, product, shop.pickup.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shippingMethodId").value(shop.express.getId()));

        checkout(shop, product, shop.pickup.getId(), 10000)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("El envío que elegiste ya no está disponible. Revisa cómo quieres "
                        + "recibir tu pedido y confirma de nuevo."))
                .andExpect(jsonPath("$.fieldErrors").doesNotExist());
        assertThat(ordersOf(shop)).isEmpty();
    }

    @Test
    @DisplayName("Un método de otra tienda no se puede elegir")
    void aMethodOfAnotherStoreIsNotAnOption() throws Exception {
        Shop shop = shop("choice-own");
        Shop other = shop("choice-other");

        checkout(shop, product(shop, 10000), other.pickup.getId(), null).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("Con un producto «solo retiro», todo el pedido se retira")
    void aPickupOnlyProductMakesTheWholeOrderAPickup() throws Exception {
        Shop shop = shop("choice-pickup-only");
        Product cement = pickupOnly(product(shop, 5000));
        Product hammer = product(shop, 10000);
        String both = line(cement) + "," + line(hammer);

        calculate(shop, both, null)
                .andExpect(jsonPath("$.shippingOptions[*].name", contains("Retiro en tienda")))
                .andExpect(jsonPath("$.shippingMethodId").value(shop.pickup.getId()))
                .andExpect(jsonPath("$.pickupOnlyProductIds", contains(cement.getId().intValue())));
        // Una petición directa tampoco consigue que se lo despachen.
        checkout(shop, both, shop.delivery.getId(), null).andExpect(status().isConflict());

        assertThat(created(checkout(shop, both, shop.pickup.getId(), 15000)).isPickup()).isTrue();
    }

    @Test
    @DisplayName("También si lo que va al carrito es una de sus variantes, y dos tallas cuentan una vez")
    void aVariantOfAPickupOnlyProductCounts() throws Exception {
        Shop shop = shop("choice-variant");
        Product cement = pickupOnly(createVariableProduct(shop.store, createCategory(shop.store, "Cat"), "Cemento"));
        var size = createAttribute(shop.store, "Saco", org.uvo.uvostore.entity.catalog.enums.AttributeType.BUTTON, "25 kg", "42 kg");
        ProductVariation small = createVariation(cement, "CEM-25", BigDecimal.valueOf(5000), 5, valueOf(size, "25 kg"));
        ProductVariation large = createVariation(cement, "CEM-42", BigDecimal.valueOf(8000), 5, valueOf(size, "42 kg"));

        calculate(shop, variationLine(small) + "," + variationLine(large), null)
                .andExpect(jsonPath("$.shippingOptions[*].pickup", contains(true)))
                .andExpect(jsonPath("$.pickupOnlyProductIds", contains(cement.getId().intValue())));
    }

    @Test
    @DisplayName("Un producto «solo retiro» sin retiro en esa comuna: se dice cuál es, y no se crea la orden")
    void aPickupOnlyProductWithoutPickupIsRefused() throws Exception {
        Shop shop = shop("choice-no-pickup");
        Product cement = pickupOnly(product(shop, 5000));
        deactivate(shop.pickup);

        calculate(shop, cement, null)
                .andExpect(jsonPath("$.shippingAvailable").value(false))
                .andExpect(jsonPath("$.shippingOptions", empty()))
                .andExpect(jsonPath("$.shippingMethodId").value(nullValue()))
                .andExpect(jsonPath("$.pickupOnlyProductIds", contains(cement.getId().intValue())));
        checkout(shop, cement, null, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("«" + cement.getName() + "» solo se retira en tienda, y no hay retiro "
                        + "disponible para Santiago, Metropolitana. Quítalo del carrito o elige otra dirección."));
        assertThat(ordersOf(shop)).isEmpty();
    }

    @Test
    @DisplayName("El envío gratis de la configuración general vale para la opción marcada: el exprés sigue costando")
    void freeShippingAppliesOnlyToTheDefaultOption() throws Exception {
        Shop shop = shop("choice-free");
        setSetting(shop.store, "free_shipping_enabled", "true");
        setSetting(shop.store, "free_shipping_threshold", "5000");
        Product product = product(shop, 10000);

        calculate(shop, product, null)
                .andExpect(jsonPath("$.shippingMethodId").value(shop.delivery.getId()))
                .andExpect(jsonPath("$.shippingCost").value(0))
                .andExpect(jsonPath("$.shippingOptions[*].cost", contains(0, 7990, 0)));
        calculate(shop, product, shop.express.getId()).andExpect(jsonPath("$.shippingCost").value(7990));
    }

    @Test
    @DisplayName("Con el envío apagado no se cobra la tarifa de una zona que calza, ni se ofrece nada")
    void nothingIsChargedWithShippingOff() throws Exception {
        // Antes el costo de la zona se sumaba igual al total, y el resumen no lo mostraba: la tienda «no cobra envío».
        Shop shop = shop("choice-off");
        disableShipping(shop.store);
        Product cement = pickupOnly(product(shop, 5000));

        calculate(shop, cement, null)
                .andExpect(jsonPath("$.shippingEnabled").value(false))
                .andExpect(jsonPath("$.shippingAvailable").value(true))
                .andExpect(jsonPath("$.shippingCost").value(0))
                .andExpect(jsonPath("$.total").value(5000))
                .andExpect(jsonPath("$.shippingOptions", empty()));

        Order order = created(checkout(shop, cement, null, 5000));
        assertThat(order.getTotal()).isEqualByComparingTo("5000");
        assertThat(order.getShippingMethod()).isNull();
        assertThat(order.isPickup()).isFalse();
    }

    // --- fixtures ----------------------------------------------------------------------------------

    /** Una zona para Santiago con despacho a $3.990, exprés a $7.990 y retiro gratis. Sin IVA, para leer los totales. */
    private record Shop(Store store, ShippingZone zone, ShippingMethod delivery, ShippingMethod express,
                        ShippingMethod pickup) {
    }

    private Shop shop(String slug) {
        Store store = createStore(slug);
        setSetting(store, "tax_rate", "0");
        ShippingZone zone = new ShippingZone();
        zone.setStore(store);
        zone.setName("Santiago");
        zone.setRegions(List.of("RM"));
        zone.setCommunes(List.of("Santiago"));
        zone.setActive(true);
        zone = zoneRepository.save(zone);

        ShippingMethod pickup = method(store, "Retiro en tienda", ShippingMethodType.PICKUP, 1, 1);
        pickup.setDescription("Av. Matta 123, de 10 a 18");
        pickup = methodRepository.save(pickup);
        rate(zone, pickup, 0);
        ShippingMethod express = method(store, "Exprés", ShippingMethodType.COURIER, null, null);
        rate(zone, express, 7990);
        ShippingMethod delivery = method(store, "Despacho", ShippingMethodType.COURIER, 2, 4);
        rate(zone, delivery, 3990);
        return new Shop(store, zone, delivery, express, pickup);
    }

    private ShippingMethod method(Store store, String name, ShippingMethodType type, Integer minDays, Integer maxDays) {
        ShippingMethod method = new ShippingMethod();
        method.setStore(store);
        method.setName(name);
        method.setCode("metodo-" + nextSeq());
        method.setType(type);
        method.setMinDeliveryDays(minDays);
        method.setMaxDeliveryDays(maxDays);
        method.setActive(true);
        return methodRepository.save(method);
    }

    private void rate(ShippingZone zone, ShippingMethod method, long cost) {
        ShippingRate rate = new ShippingRate();
        rate.setStore(zone.getStore());
        rate.setZone(zone);
        rate.setMethod(method);
        rate.setName("Tarifa");
        rate.setRateType(cost == 0 ? RateType.FREE : RateType.FLAT);
        rate.setFlatRate(BigDecimal.valueOf(cost));
        rate.setActive(true);
        rateRepository.save(rate);
    }

    private void deactivate(ShippingMethod method) {
        method.setActive(false);
        methodRepository.save(method);
    }

    private Product product(Shop shop, long price) {
        return createProduct(shop.store, createCategory(shop.store, "Cat"), "Producto", BigDecimal.valueOf(price));
    }

    private Product pickupOnly(Product product) {
        product.setPickupOnly(true);
        return productRepository.save(product);
    }

    private static String line(Product product) {
        return "{\"id\":%d,\"type\":\"product\",\"quantity\":1}".formatted(product.getId());
    }

    private static String variationLine(ProductVariation variation) {
        return "{\"id\":%d,\"type\":\"variation\",\"quantity\":1}".formatted(variation.getId());
    }

    private ResultActions calculate(Shop shop, Product product, Long methodId) throws Exception {
        return calculate(shop, line(product), methodId);
    }

    private ResultActions calculate(Shop shop, String lines, Long methodId) throws Exception {
        return mockMvc.perform(post("/api/v1/cart/calculate")
                        .header("Host", hostHeader(shop.store))
                        .contentType("application/json")
                        .content("""
                                {"items":[%s],"region":"Metropolitana","commune":"Santiago","shippingMethodId":%s}
                                """.formatted(lines, methodId)))
                .andExpect(status().isOk());
    }

    private ResultActions checkout(Shop shop, Product product, Long methodId, Integer expectedTotal) throws Exception {
        return checkout(shop, line(product), methodId, expectedTotal);
    }

    private ResultActions checkout(Shop shop, String lines, Long methodId, Integer expectedTotal) throws Exception {
        return mockMvc.perform(post("/api/v1/checkout")
                .header("Host", hostHeader(shop.store))
                .contentType("application/json")
                .content("""
                        {
                          "customer": {"email":"a@test.local","firstName":"A","lastName":"B","phone":"+56911111111"},
                          "shippingAddress": {"addressLine1":"Calle 1","city":"Santiago","state":"RM","postalCode":"8320000","country":"CL"},
                          "region": "Metropolitana", "commune": "Santiago",
                          "items": [%s], "paymentMethod": "manual", "shippingMethodId": %s, "expectedTotal": %s
                        }
                        """.formatted(lines, methodId, expectedTotal)));
    }

    private Order created(ResultActions result) throws Exception {
        String body = result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return orderRepository.findById(objectMapper.readTree(body).get("orderId").asLong()).orElseThrow();
    }

    private ResultActions track(Shop shop, Order order) throws Exception {
        return mockMvc.perform(get("/api/v1/orders/track").param("order_number", order.getOrderNumber())
                        .header("Host", hostHeader(shop.store)))
                .andExpect(status().isOk());
    }

    private List<Order> ordersOf(Shop shop) {
        return orderRepository.findAll().stream().filter(o -> o.getStore().getId().equals(shop.store.getId())).toList();
    }
}
