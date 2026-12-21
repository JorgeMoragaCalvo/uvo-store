package org.uvo.uvostore.order;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S12, contrato v2 §8.1. El comprador puede dar su RUT en el checkout para que la boleta salga a su nombre. Es
 * opcional, se guarda normalizado y un RUT inválido se rechaza sin repetirlo en el mensaje: es un dato personal.
 */
class CheckoutBuyerTaxIdTest extends IntegrationTestSupport {

    @Autowired
    private OrderRepository orderRepository;

    @Test
    @DisplayName("Un RUT escrito con puntos queda normalizado en la orden, y el panel lo ve")
    void aValidTaxIdIsStoredNormalized() throws Exception {
        Store store = createStore("rut-ok");
        Order order = orderOf(store, checkout(store, "\"12.345.678-5\""));

        assertThat(order.getBuyerTaxId()).isEqualTo("12345678-5");

        String token = loginAdmin(store, createAdmin(store, "rut"));
        mockMvc.perform(get("/api/admin/orders/" + order.getId())
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buyerTaxId").value("12345678-5"));
    }

    @Test
    @DisplayName("Sin RUT, o en blanco, la orden queda a consumidor final")
    void withoutTaxIdTheOrderHasNone() throws Exception {
        Store absent = createStore("rut-sin");
        Store blank = createStore("rut-blanco");

        assertThat(orderOf(absent, checkout(absent, null)).getBuyerTaxId()).isNull();
        assertThat(orderOf(blank, checkout(blank, "\"  \"")).getBuyerTaxId()).isNull();
    }

    @Test
    @DisplayName("Un RUT inválido es 400 con un mensaje que no lo repite")
    void anInvalidTaxIdIs400WithoutEchoingIt() throws Exception {
        Store store = createStore("rut-mal");
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));

        mockMvc.perform(post("/api/v1/checkout").header("Host", hostHeader(store)).contentType("application/json")
                        .content(body(product, "\"12.345.678-9\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("RUT para la boleta no es válido")))
                .andExpect(content().string(not(containsString("12.345.678"))));
    }

    @Test
    @DisplayName("El seguimiento público no muestra el RUT")
    void trackingDoesNotExposeTheTaxId() throws Exception {
        Store store = createStore("rut-track");
        Order order = orderOf(store, checkout(store, "\"12345678-5\""));

        mockMvc.perform(get("/api/v1/orders/track").param("order_number", order.getOrderNumber())
                        .header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("12345678"))));
    }

    // ------------------------------------------------------------------------------------------------------------

    private String checkout(Store store, String taxIdJson) throws Exception {
        disableShipping(store);
        Product product = createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(10000));
        return mockMvc.perform(post("/api/v1/checkout").header("Host", hostHeader(store))
                        .contentType("application/json").content(body(product, taxIdJson)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private Order orderOf(Store store, String response) throws Exception {
        long id = objectMapper.readTree(response).get("orderId").asLong();
        return orderRepository.findById(id).orElseThrow();
    }

    private static String body(Product product, String taxIdJson) {
        String taxId = taxIdJson == null ? "" : ",\"taxId\":" + taxIdJson;
        return """
                {
                  "customer": {"email":"rut-%d@test.local","firstName":"Maria","lastName":"Gonzalez","phone":"+56911111111"%s},
                  "shippingAddress": {"addressLine1":"Calle 1","city":"Santiago","state":"RM","postalCode":"8320000","country":"CL"},
                  "region": "RM", "commune": "Santiago",
                  "items": [{"id":%d,"type":"product","quantity":1}],
                  "paymentMethod": "manual"
                }
                """.formatted(product.getId(), taxId, product.getId());
    }
}
