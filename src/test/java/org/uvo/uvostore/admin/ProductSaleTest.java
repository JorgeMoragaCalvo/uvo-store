package org.uvo.uvostore.admin;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.ProductVariationRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Ofertas desde el panel: el formulario enviaba siempre {@code isOnSale=false}, así que no había forma de
 * poner una oferta y la que entrara por API se borraba en el siguiente guardado. Además, «Ofertas» solo
 * miraba {@code isOnSale}: mostraba ofertas vencidas o imposibles, que se cobraban a precio normal.
 */
class ProductSaleTest extends IntegrationTestSupport {

    @Autowired
    private ProductVariationRepository variationRepository;

    @Test
    @DisplayName("Una oferta con fechas se guarda desde el panel y /pricing la devuelve sin aplicar")
    void aSaleIsSavedFromThePanelAndPricingShowsTheRegularPrice() throws Exception {
        Store store = createStore("sale-admin");
        String token = loginAdmin(store, createAdmin(store, "sale-admin"));
        Instant startsAt = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        Instant endsAt = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);

        String created = mockMvc.perform(simpleProduct(multipart("/api/admin/products"), store, token, "10000")
                        .param("isOnSale", "true")
                        .param("salePrice", "7990")
                        // Lo que manda el formulario: Date.toISOString(), con milisegundos.
                        .param("saleStartsAt", startsAt.toString().replace("Z", ".000Z"))
                        .param("saleEndsAt", endsAt.toString())
                        // Un porcentaje desincronizado del cliente no se guarda: se recalcula.
                        .param("discountPercentage", "50"))
                .andExpect(status().isOk())
                // El DTO de la tienda trae el precio vigente.
                .andExpect(jsonPath("$.price").value(7990))
                .andExpect(jsonPath("$.compareAtPrice").value(10000))
                .andReturn().getResponse().getContentAsString();
        long productId = objectMapper.readTree(created).get("id").asLong();

        mockMvc.perform(get("/api/admin/products/" + productId + "/pricing")
                        .header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.regularPrice").value(10000))
                .andExpect(jsonPath("$.onSale").value(true))
                .andExpect(jsonPath("$.salePrice").value(7990))
                .andExpect(jsonPath("$.discountPercentage").value(20))
                .andExpect(jsonPath("$.saleStartsAt").value(startsAt.toString()))
                .andExpect(jsonPath("$.saleEndsAt").value(endsAt.toString()));
    }

    @Test
    @DisplayName("Apagar la oferta la conserva guardada, sin validarla")
    void switchingTheSaleOffKeepsItStored() throws Exception {
        Store store = createStore("sale-off");
        String token = loginAdmin(store, createAdmin(store, "sale-off"));
        Product product = createProduct(store, createCategory(store, "Cat"), "Prod", new BigDecimal("10000"));

        mockMvc.perform(simpleProduct(put(product), store, token, "10000")
                        .param("isOnSale", "false")
                        .param("salePrice", "12000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(10000))
                .andExpect(jsonPath("$.compareAtPrice").doesNotExist());

        Product saved = productRepository.findById(product.getId()).orElseThrow();
        assertThat(saved.isOnSale()).isFalse();
        assertThat(saved.getSalePrice()).isEqualByComparingTo("12000");
        assertThat(saved.getDiscountPercentage()).isNull();
    }

    @Test
    @DisplayName("Una oferta encendida que no se podría cobrar se rechaza con 400 y no cambia nada")
    void anIncoherentSaleIsRejected() throws Exception {
        Store store = createStore("sale-bad");
        String token = loginAdmin(store, createAdmin(store, "sale-bad"));
        Product product = createProduct(store, createCategory(store, "Cat"), "Prod", new BigDecimal("10000"));
        Instant now = Instant.now();

        mockMvc.perform(simpleProduct(put(product), store, token, "10000")
                        .param("isOnSale", "true"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("mayor que 0")));

        mockMvc.perform(simpleProduct(put(product), store, token, "10000")
                        .param("isOnSale", "true")
                        .param("salePrice", "10000"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("menor que el precio normal")));

        mockMvc.perform(simpleProduct(put(product), store, token, "10000")
                        .param("isOnSale", "true")
                        .param("salePrice", "7990")
                        .param("saleStartsAt", now.toString())
                        .param("saleEndsAt", now.minus(1, ChronoUnit.DAYS).toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("posterior a la de inicio")));

        Product saved = productRepository.findById(product.getId()).orElseThrow();
        assertThat(saved.isOnSale()).isFalse();
        assertThat(saved.getSalePrice()).isNull();
    }

    @Test
    @DisplayName("Un producto con variantes no acepta la oferta del producto")
    void aVariableProductRejectsAProductLevelSale() throws Exception {
        Store store = createStore("sale-var");
        String token = loginAdmin(store, createAdmin(store, "sale-var"));
        Product parent = variableProduct(store, createCategory(store, "Cat"), "15000", null, true);

        mockMvc.perform(simpleProduct(put(parent), store, token, "0")
                        .param("isOnSale", "true")
                        .param("salePrice", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("precio de comparación")));
    }

    @Test
    @DisplayName("/pricing de un producto de otra tienda es 404")
    void pricingRejectsAnotherStoresProduct() throws Exception {
        Store storeA = createStore("sale-cross-a");
        Store storeB = createStore("sale-cross-b");
        User adminA = createAdmin(storeA, "sale-cross-a");
        Product productB = createProduct(storeB, createCategory(storeB, "Cat"), "Prod B", BigDecimal.TEN);

        mockMvc.perform(get("/api/admin/products/" + productB.getId() + "/pricing")
                        .header("Host", hostHeader(storeA))
                        .header("Authorization", "Bearer " + loginAdmin(storeA, adminA)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("«Ofertas» muestra solo lo que hoy se cobra rebajado, con variantes incluidas")
    void theDealsFilterShowsOnlyWhatIsDiscountedNow() throws Exception {
        Store store = createStore("sale-filter");
        Category category = createCategory(store, "Cat");
        Instant now = Instant.now();

        Product current = onSale(store, category, "7990", null, now.plus(1, ChronoUnit.DAYS));
        Product noWindow = onSale(store, category, "5000", null, null);
        onSale(store, category, "7990", null, now.minus(1, ChronoUnit.DAYS));    // vencida
        onSale(store, category, "7990", now.plus(1, ChronoUnit.DAYS), null);     // futura
        onSale(store, category, "10000", null, null);                             // no rebaja
        onSale(store, category, "0", null, null);                                 // sin precio
        createProduct(store, category, "Sin oferta", new BigDecimal("10000"));
        Product variableOnSale = variableProduct(store, category, "15000", "20000", true);
        variableProduct(store, category, "15000", "20000", false);                // variante inactiva
        variableProduct(store, category, "15000", null, true);                    // sin precio tachado

        String body = mockMvc.perform(get("/api/v1/products")
                        .param("on_sale", "true")
                        .param("per_page", "50")
                        .header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<Long> ids = new ArrayList<>();
        objectMapper.readTree(body).get("content").forEach(node -> ids.add(node.get("id").asLong()));
        assertThat(ids).containsExactlyInAnyOrder(current.getId(), noWindow.getId(), variableOnSale.getId());
    }

    // --- fixtures ----------------------------------------------------------------------------------

    private MockMultipartHttpServletRequestBuilder put(Product product) {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/admin/products/" + product.getId());
        request.with(req -> {
            req.setMethod("PUT");
            return req;
        });
        return request;
    }

    private MockMultipartHttpServletRequestBuilder simpleProduct(MockMultipartHttpServletRequestBuilder request,
                                                                 Store store, String token, String price) {
        return (MockMultipartHttpServletRequestBuilder) request
                .header("Host", hostHeader(store))
                .header("Authorization", "Bearer " + token)
                .param("productType", "simple")
                .param("name", "Zapatillas " + nextSeq())
                .param("active", "true")
                .param("isFeatured", "false")
                .param("isNew", "false")
                .param("sortOrder", "0")
                .param("sku", "ZAP-" + nextSeq())
                .param("price", price)
                .param("stock", "5")
                .param("manageStock", "true");
    }

    private Product onSale(Store store, Category category, String salePrice, Instant startsAt, Instant endsAt) {
        Product product = createProduct(store, category, "Oferta", new BigDecimal("10000"));
        product.setOnSale(true);
        product.setSalePrice(new BigDecimal(salePrice));
        product.setSaleStartsAt(startsAt);
        product.setSaleEndsAt(endsAt);
        return productRepository.save(product);
    }

    private Product variableProduct(Store store, Category category, String price, String compareAtPrice,
                                    boolean active) {
        Product parent = createProduct(store, category, "Variable", BigDecimal.ZERO);
        parent.setProductType(ProductType.VARIABLE);
        parent.setManageStock(false);
        parent = productRepository.save(parent);
        ProductVariation variation = new ProductVariation();
        variation.setStore(store);
        variation.setProduct(parent);
        variation.setSku("VAR-" + nextSeq());
        variation.setPrice(new BigDecimal(price));
        variation.setCompareAtPrice(compareAtPrice != null ? new BigDecimal(compareAtPrice) : null);
        variation.setStock(5);
        variation.setActive(active);
        variationRepository.save(variation);
        return parent;
    }
}
