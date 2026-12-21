package org.uvo.uvostore.catalog;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.shipping.ShippingMethod;
import org.uvo.uvostore.entity.shipping.ShippingRate;
import org.uvo.uvostore.entity.shipping.ShippingZone;
import org.uvo.uvostore.entity.shipping.enums.RateType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.ShippingMethodRepository;
import org.uvo.uvostore.repository.ShippingRateRepository;
import org.uvo.uvostore.repository.ShippingZoneRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Etapa 5 por rubro. Lo que el formulario de producto dice sobre el despacho: el peso de un producto simple, que hasta ahora
 * solo se podía poner en una variante (con una tarifa por peso, un producto simple viajaba como si pesara 0 kg), y «Solo
 * retiro en tienda».
 */
class ProductDeliveryFieldsTest extends IntegrationTestSupport {

    @Autowired
    private ShippingZoneRepository zoneRepository;
    @Autowired
    private ShippingMethodRepository methodRepository;
    @Autowired
    private ShippingRateRepository rateRepository;

    @Test
    @DisplayName("Se guardan al crear, se ven en la ficha y se conservan si una edición no los trae")
    void theyAreSavedAndKeptWhenAbsent() throws Exception {
        Store store = createStore("delivery-fields");
        String token = loginAdmin(store, createAdmin(store, "delivery-fields"));

        String created = send(store, token, multipart("/api/admin/products")
                .param("weight", "25.5").param("pickupOnly", "true"), "simple")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weight").value(25.5))
                .andExpect(jsonPath("$.pickupOnly").value(true))
                .andReturn().getResponse().getContentAsString();
        long id = objectMapper.readTree(created).get("id").asLong();
        String slug = objectMapper.readTree(created).get("slug").asText();

        send(store, token, put(id), "simple")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weight").value(25.5))
                .andExpect(jsonPath("$.pickupOnly").value(true));
        mockMvc.perform(get("/api/v1/products/" + slug).header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pickupOnly").value(true));

        send(store, token, put(id).param("weight", "0").param("pickupOnly", "false"), "simple")
                .andExpect(jsonPath("$.weight").value(0))
                .andExpect(jsonPath("$.pickupOnly").value(false));
    }

    @Test
    @DisplayName("Un producto nuevo sin decirlo se puede despachar, y un peso negativo se rechaza sin guardar nada")
    void theDefaultsAndTheNegativeWeight() throws Exception {
        Store store = createStore("delivery-default");
        String token = loginAdmin(store, createAdmin(store, "delivery-default"));

        String created = send(store, token, multipart("/api/admin/products"), "simple")
                .andExpect(jsonPath("$.pickupOnly").value(false))
                .andReturn().getResponse().getContentAsString();
        long id = objectMapper.readTree(created).get("id").asLong();

        send(store, token, put(id).param("weight", "-1").param("pickupOnly", "true"), "simple")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("El peso del producto no puede ser negativo."));
        Product product = productRepository.findById(id).orElseThrow();
        assertThat(product.isPickupOnly()).isFalse();
    }

    @Test
    @DisplayName("Con variantes, «solo retiro» es del producto y el peso se ignora: va en cada variante")
    void aVariableProductTakesOnlyThePickupFlag() throws Exception {
        Store store = createStore("delivery-variable");
        String token = loginAdmin(store, createAdmin(store, "delivery-variable"));

        send(store, token, multipart("/api/admin/products").param("weight", "3").param("pickupOnly", "true"), "variable")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weight").value(nullValue()))
                .andExpect(jsonPath("$.pickupOnly").value(true));
    }

    @Test
    @DisplayName("El peso de un producto simple se cobra en una tarifa por peso")
    void theWeightOfASimpleProductIsCharged() throws Exception {
        Store store = createStore("delivery-weight");
        setSetting(store, "tax_rate", "0");
        ShippingZone zone = new ShippingZone();
        zone.setStore(store);
        zone.setName("RM");
        zone.setRegions(List.of("RM"));
        zone.setActive(true);
        zone = zoneRepository.save(zone);
        ShippingMethod method = new ShippingMethod();
        method.setStore(store);
        method.setName("Despacho");
        method.setCode("metodo-" + nextSeq());
        method.setActive(true);
        method = methodRepository.save(method);
        ShippingRate rate = new ShippingRate();
        rate.setStore(store);
        rate.setZone(zone);
        rate.setMethod(method);
        rate.setName("Por peso");
        rate.setRateType(RateType.WEIGHT_BASED);
        rate.setBaseWeightRate(BigDecimal.valueOf(2000));
        rate.setWeightRatePerKg(BigDecimal.valueOf(100));
        rate.setActive(true);
        rateRepository.save(rate);
        Product cement = createProduct(store, createCategory(store, "Cat"), "Cemento", BigDecimal.valueOf(5000));
        cement.setWeight(BigDecimal.valueOf(25));
        productRepository.save(cement);

        mockMvc.perform(post("/api/v1/cart/calculate").header("Host", hostHeader(store)).contentType("application/json")
                        .content("""
                                {"items":[{"id":%d,"type":"product","quantity":2}],"region":"RM","commune":"Santiago"}
                                """.formatted(cement.getId())))
                .andExpect(status().isOk())
                // 2.000 + 50 kg × 100.
                .andExpect(jsonPath("$.shippingCost").value(7000));
    }

    private static MockMultipartHttpServletRequestBuilder put(long id) {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/admin/products/" + id);
        request.with(req -> {
            req.setMethod("PUT");
            return req;
        });
        return request;
    }

    private ResultActions send(Store store, String token, MockMultipartHttpServletRequestBuilder request, String type)
            throws Exception {
        request.header("Host", hostHeader(store)).header("Authorization", "Bearer " + token);
        request.param("productType", type).param("name", "Cemento 25 kg").param("active", "true")
                .param("isFeatured", "false").param("isNew", "false").param("sortOrder", "0").param("isOnSale", "false");
        if (type.equals("simple")) {
            request.param("sku", "CEM-" + store.getId()).param("price", "5000").param("stock", "5").param("manageStock", "true");
        }
        return mockMvc.perform(request);
    }
}
