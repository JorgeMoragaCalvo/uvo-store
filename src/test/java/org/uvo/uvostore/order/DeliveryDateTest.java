package org.uvo.uvostore.order;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.uvo.uvostore.entity.catalog.Product;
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
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * V47. El comprador elige el día de entrega o de retiro, si el método lo pide.
 *
 * <p>Los métodos de estas pruebas trabajan todos los días, sin preparación ni hora de corte, y ofrecen 3 días adelante: hoy y los
 * 3 siguientes, en la zona horaria de la plataforma. Así no dependen del día ni de la hora en que se corran.
 */
class DeliveryDateTest extends IntegrationTestSupport {

    private static final String DATE_GONE = "El día que elegiste ya no está disponible. Elige otro y confirma de nuevo.";

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private ShippingZoneRepository zoneRepository;
    @Autowired
    private ShippingMethodRepository methodRepository;
    @Autowired
    private ShippingRateRepository rateRepository;

    private final LocalDate today = LocalDate.now(ZoneId.of("America/Santiago"));

    @Test
    @DisplayName("La cotización trae los días de cada método que los pide; el que no, ninguno")
    void theQuoteListsTheDays() throws Exception {
        Shop shop = shop("date-quote");

        calculate(shop, product(shop), shop.delivery.getId())
                .andExpect(jsonPath("$.shippingOptions[*].name", contains("Despacho", "Retiro en tienda")))
                .andExpect(jsonPath("$.shippingOptions[0].deliveryDates",
                        contains(day(0), day(1), day(2), day(3))))
                .andExpect(jsonPath("$.shippingOptions[1].deliveryDates").value(nullValue()));
    }

    @Test
    @DisplayName("Sin día no se crea la orden: 400 con qué falta")
    void theDayIsRequired() throws Exception {
        Shop shop = shop("date-required");

        checkout(shop, product(shop), shop.delivery.getId(), null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Elige el día en que quieres recibir tu pedido."));
        assertThat(ordersOf(shop)).isEmpty();
    }

    @Test
    @DisplayName("Un día que no se ofrece es un 409: fuera del plazo, pasado o cerrado por la tienda")
    void aDayThatIsNotOfferedIsAConflict() throws Exception {
        Shop shop = shop("date-gone");
        Product product = product(shop);
        String token = admin(shop);

        checkout(shop, product, shop.delivery.getId(), today.plusDays(4))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(DATE_GONE));
        checkout(shop, product, shop.delivery.getId(), today.minusDays(1)).andExpect(status().isConflict());

        // El comerciante cierra mañana: deja de ofrecerse en la cotización y el checkout lo rechaza.
        mockMvc.perform(auth(post("/api/admin/shipping/closed-dates"), shop, token)
                        .contentType("application/json").content("{\"date\":\"" + day(1) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value(day(1)));
        calculate(shop, product, shop.delivery.getId())
                .andExpect(jsonPath("$.shippingOptions[0].deliveryDates", contains(day(0), day(2), day(3))));
        checkout(shop, product, shop.delivery.getId(), today.plusDays(1))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(DATE_GONE));
        assertThat(ordersOf(shop)).isEmpty();
    }

    @Test
    @DisplayName("El día elegido queda en la orden, en el panel (detalle, lista y filtro) y en el seguimiento")
    void theChosenDayIsRecordedAndShown() throws Exception {
        Shop shop = shop("date-stored");
        Order order = created(checkout(shop, product(shop), shop.delivery.getId(), today.plusDays(2)));
        assertThat(order.getDeliveryDate()).isEqualTo(today.plusDays(2));

        String token = admin(shop);
        mockMvc.perform(auth(get("/api/admin/orders/" + order.getId()), shop, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryDate").value(day(2)));
        mockMvc.perform(auth(get("/api/admin/orders").param("deliveryDate", day(2)), shop, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id").value(contains(order.getId().intValue())))
                .andExpect(jsonPath("$.content[0].deliveryDate").value(day(2)));
        mockMvc.perform(auth(get("/api/admin/orders").param("deliveryDate", day(3)), shop, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", empty()));
        mockMvc.perform(auth(get("/api/admin/orders").param("deliveryDate", "mañana"), shop, token))
                .andExpect(status().isBadRequest());
        track(shop, order).andExpect(jsonPath("$.deliveryDate").value(day(2)));
    }

    @Test
    @DisplayName("Reintentar la misma compra con otro día cambia el día de la misma orden")
    void aRetryWithAnotherDayUpdatesTheSameOrder() throws Exception {
        Shop shop = shop("date-retry");
        Product product = product(shop);

        Order first = created(checkout(shop, product, shop.delivery.getId(), today.plusDays(1)));
        Order second = created(checkout(shop, product, shop.delivery.getId(), today.plusDays(3)));

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(orderRepository.findById(first.getId()).orElseThrow().getDeliveryDate()).isEqualTo(today.plusDays(3));
        // Y un día que ya no se ofrece tampoco entra por el reintento.
        checkout(shop, product, shop.delivery.getId(), today.plusDays(9)).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("Con un método que no pide el día, lo que se mande se ignora")
    void aMethodThatDoesNotAskIgnoresTheDay() throws Exception {
        Shop shop = shop("date-ignored");

        Order order = created(checkout(shop, product(shop), shop.pickup.getId(), today.plusDays(1)));

        assertThat(order.isPickup()).isTrue();
        assertThat(order.getDeliveryDate()).isNull();
        track(shop, order).andExpect(jsonPath("$.deliveryDate").value(nullValue()));
    }

    @Test
    @DisplayName("Un retiro que pide el día dice «retirar» si falta; sin ningún día para elegir, 409")
    void aPickupAsksForThePickupDay() throws Exception {
        Shop shop = shop("date-pickup");
        Product product = product(shop);
        asksForTheDay(shop.pickup);

        checkout(shop, product, shop.pickup.getId(), null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Elige el día en que quieres retirar tu pedido."));

        // Solo los domingos, y el único domingo del plazo está cerrado.
        shop.pickup.setDeliveryWeekdays(64);
        shop.pickup.setDeliveryWindowDays(6);
        methodRepository.save(shop.pickup);
        LocalDate sunday = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY));
        jdbcTemplate.update("INSERT INTO delivery_closed_dates (store_id, closed_on) VALUES (?, ?)", shop.store.getId(), sunday);

        calculate(shop, product, shop.pickup.getId())
                .andExpect(jsonPath("$.shippingOptions[1].deliveryDates", empty()));
        checkout(shop, product, shop.pickup.getId(), sunday)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("«Retiro en tienda» no tiene días disponibles por ahora. Elige otra "
                        + "forma de recibir tu pedido."));
    }

    @Test
    @DisplayName("Días cerrados: se listan los que vienen en orden; uno pasado o repetido no; se quitan solo los propios")
    void closedDates() throws Exception {
        Shop shop = shop("date-closed");
        Shop other = shop("date-closed-other");
        String token = admin(shop);

        long later = idOf(closeDay(shop, token, today.plusDays(10)).andExpect(status().isOk()));
        closeDay(shop, token, today).andExpect(status().isOk());
        jdbcTemplate.update("INSERT INTO delivery_closed_dates (store_id, closed_on) VALUES (?, ?)",
                shop.store.getId(), today.minusDays(5));
        closeDay(shop, token, today.minusDays(1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Elige un día desde hoy en adelante."));
        closeDay(shop, token, today)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Ese día ya está cerrado."));
        closeDay(shop, token, null).andExpect(status().isBadRequest());

        mockMvc.perform(auth(get("/api/admin/shipping/closed-dates"), shop, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].date", contains(day(0), day(10))));

        // Otra tienda no los ve ni los puede quitar.
        String otherToken = admin(other);
        mockMvc.perform(auth(get("/api/admin/shipping/closed-dates"), other, otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", empty()));
        mockMvc.perform(auth(delete("/api/admin/shipping/closed-dates/" + later), other, otherToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(auth(delete("/api/admin/shipping/closed-dates/" + later), shop, token))
                .andExpect(status().isNoContent());
        mockMvc.perform(auth(get("/api/admin/shipping/closed-dates"), shop, token))
                .andExpect(jsonPath("$[*].date", contains(day(0))));
    }

    @Test
    @DisplayName("Quien solo ve los envíos lista los días cerrados, pero no los cambia")
    void closedDatesNeedShippingManage() throws Exception {
        Shop shop = shop("date-perm");
        String viewer = loginAdmin(shop.store, createAdminWithPermissions(shop.store, "date-viewer", "shipping.view"));

        mockMvc.perform(auth(get("/api/admin/shipping/closed-dates"), shop, viewer)).andExpect(status().isOk());
        closeDay(shop, viewer, today).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("El método guarda su calendario y lo devuelve; con el día encendido se valida")
    void theMethodFormSavesAndValidatesTheCalendar() throws Exception {
        Shop shop = shop("date-form");
        String token = admin(shop);

        String saved = mockMvc.perform(auth(post("/api/admin/shipping/methods"), shop, token)
                        .contentType("application/json")
                        .content(methodJson(true, "[\"monday\",\"FRIDAY\",\"SATURDAY\"]", 2, "\"14:30\"", 14)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryDateEnabled").value(true))
                .andExpect(jsonPath("$.deliveryWeekdays", contains("MONDAY", "FRIDAY", "SATURDAY")))
                .andExpect(jsonPath("$.deliveryLeadDays").value(2))
                .andExpect(jsonPath("$.deliveryCutoffTime").value("14:30"))
                .andExpect(jsonPath("$.deliveryWindowDays").value(14))
                .andReturn().getResponse().getContentAsString();
        long id = objectMapper.readTree(saved).get("id").asLong();
        ShippingMethod method = methodRepository.findById(id).orElseThrow();
        assertThat(method.getDeliveryWeekdays()).isEqualTo(1 + 16 + 32);

        // Sin los campos, el calendario sigue como estaba: un cliente que no los conoce no borra nada.
        mockMvc.perform(auth(put("/api/admin/shipping/methods/" + id), shop, token)
                        .contentType("application/json")
                        .content("{\"name\":\"Despacho\",\"code\":\"form-old\",\"type\":\"COURIER\",\"hasApiIntegration\":false,"
                                + "\"active\":true,\"sortOrder\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryDateEnabled").value(true))
                .andExpect(jsonPath("$.deliveryWeekdays", contains("MONDAY", "FRIDAY", "SATURDAY")))
                .andExpect(jsonPath("$.deliveryCutoffTime").value("14:30"))
                .andExpect(jsonPath("$.deliveryWindowDays").value(14));
        // Un corte vacío lo quita.
        mockMvc.perform(auth(put("/api/admin/shipping/methods/" + id), shop, token)
                        .contentType("application/json").content(methodJson(true, null, null, "\"\"", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryWeekdays", contains("MONDAY", "FRIDAY", "SATURDAY")))
                .andExpect(jsonPath("$.deliveryLeadDays").value(2))
                .andExpect(jsonPath("$.deliveryCutoffTime").value(nullValue()));

        // Cada caso manda el calendario completo: la prueba es una transacción, y un rechazo deja sus valores en memoria.
        String monday = "[\"MONDAY\"]";
        invalid(shop, token, id, methodJson(true, "[]", 1, null, 30), "Elige al menos un día de la semana en que entregas.");
        invalid(shop, token, id, methodJson(true, monday, 61, null, 90), "Los días de preparación van de 0 a 60.");
        invalid(shop, token, id, methodJson(true, monday, 1, null, 181), "Se puede ofrecer de 1 a 180 días adelante.");
        invalid(shop, token, id, methodJson(true, monday, 5, null, 3), "Los días adelante no pueden ser menos que los de "
                + "preparación: no quedaría ningún día para elegir.");
        invalid(shop, token, id, methodJson(true, monday, 3, "\"12:00\"", 3), "Con hora de corte, los días adelante deben ser "
                + "más que los de preparación: pasada esa hora no quedaría ningún día para elegir.");
        invalid(shop, token, id, methodJson(true, monday, 1, "\"25:00\"", 30),
                "La hora de corte debe tener el formato HH:MM, por ejemplo 14:00.");
        invalid(shop, token, id, methodJson(true, "[\"FUNDAY\"]", 1, null, 30), "«FUNDAY» no es un día de la semana.");

        // Apagado, se puede dejar a medio configurar.
        mockMvc.perform(auth(put("/api/admin/shipping/methods/" + id), shop, token)
                        .contentType("application/json").content(methodJson(false, "[]", 1, null, 30)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryDateEnabled").value(false))
                .andExpect(jsonPath("$.deliveryWeekdays", empty()));
    }

    // --- fixtures ----------------------------------------------------------------------------------

    /** Una zona para Santiago con despacho a $3.990 que pide el día y retiro gratis que no. Sin IVA. */
    private record Shop(Store store, ShippingMethod delivery, ShippingMethod pickup) {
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

        ShippingMethod delivery = method(store, "Despacho", ShippingMethodType.COURIER);
        asksForTheDay(delivery);
        rate(zone, delivery, 3990);
        ShippingMethod pickup = method(store, "Retiro en tienda", ShippingMethodType.PICKUP);
        rate(zone, pickup, 0);
        return new Shop(store, delivery, pickup);
    }

    private void asksForTheDay(ShippingMethod method) {
        method.setDeliveryDateEnabled(true);
        method.setDeliveryWeekdays(127);
        method.setDeliveryLeadDays(0);
        method.setDeliveryCutoffTime(null);
        method.setDeliveryWindowDays(3);
        methodRepository.save(method);
    }

    private ShippingMethod method(Store store, String name, ShippingMethodType type) {
        ShippingMethod method = new ShippingMethod();
        method.setStore(store);
        method.setName(name);
        method.setCode("metodo-" + nextSeq());
        method.setType(type);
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

    private Product product(Shop shop) {
        return createProduct(shop.store, createCategory(shop.store, "Cat"), "Producto", BigDecimal.valueOf(10000));
    }

    private String day(int daysFromToday) {
        return today.plusDays(daysFromToday).toString();
    }

    private String admin(Shop shop) throws Exception {
        return loginAdmin(shop.store, createAdmin(shop.store, "date-admin"));
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, Shop shop, String token) {
        return request.header("Host", hostHeader(shop.store)).header("Authorization", "Bearer " + token);
    }

    private ResultActions closeDay(Shop shop, String token, LocalDate date) throws Exception {
        return mockMvc.perform(auth(post("/api/admin/shipping/closed-dates"), shop, token)
                .contentType("application/json")
                .content(date == null ? "{}" : "{\"date\":\"" + date + "\"}"));
    }

    private long idOf(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private static String methodJson(boolean enabled, String weekdays, Integer leadDays, String cutoff, Integer windowDays) {
        return """
                {"name":"Despacho","code":"form-%d","type":"COURIER","hasApiIntegration":false,"active":true,"sortOrder":0,
                 "deliveryDateEnabled":%s,"deliveryWeekdays":%s,"deliveryLeadDays":%s,"deliveryCutoffTime":%s,
                 "deliveryWindowDays":%s}
                """.formatted(System.nanoTime(), enabled, weekdays, leadDays, cutoff, windowDays);
    }

    private void invalid(Shop shop, String token, long id, String body, String message) throws Exception {
        mockMvc.perform(auth(put("/api/admin/shipping/methods/" + id), shop, token)
                        .contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(message));
    }

    private ResultActions calculate(Shop shop, Product product, Long methodId) throws Exception {
        return mockMvc.perform(post("/api/v1/cart/calculate")
                        .header("Host", hostHeader(shop.store))
                        .contentType("application/json")
                        .content("""
                                {"items":[{"id":%d,"type":"product","quantity":1}],"region":"Metropolitana","commune":"Santiago",
                                 "shippingMethodId":%s}
                                """.formatted(product.getId(), methodId)))
                .andExpect(status().isOk());
    }

    private ResultActions checkout(Shop shop, Product product, Long methodId, LocalDate deliveryDate) throws Exception {
        return mockMvc.perform(post("/api/v1/checkout")
                .header("Host", hostHeader(shop.store))
                .contentType("application/json")
                .content("""
                        {
                          "customer": {"email":"a@test.local","firstName":"A","lastName":"B","phone":"+56911111111"},
                          "shippingAddress": {"addressLine1":"Calle 1","city":"Santiago","state":"RM","postalCode":"8320000","country":"CL"},
                          "region": "Metropolitana", "commune": "Santiago",
                          "items": [{"id":%d,"type":"product","quantity":1}], "paymentMethod": "manual",
                          "shippingMethodId": %s, "deliveryDate": %s
                        }
                        """.formatted(product.getId(), methodId, deliveryDate == null ? "null" : "\"" + deliveryDate + "\"")));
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
