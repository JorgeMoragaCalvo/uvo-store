package org.uvo.uvostore.catalog;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Etapa 2 por rubro. El buscador de la tienda y el del panel encuentran por marca y por el SKU de una variante; el de la
 * tienda, también por característica. Y {@code ?brand=} filtra por una marca.
 */
class ProductSearchTest extends IntegrationTestSupport {

    private Store store;
    private Category category;
    private String token;
    private Product polera;
    private Product taza;

    @BeforeEach
    void storeWithTwoProducts() throws Exception {
        store = createStore("busqueda");
        category = createCategory(store, "Cat");
        token = loginAdmin(store, createAdmin(store, "busqueda"));

        // Con marca, dos características y dos variantes que coinciden con la misma búsqueda.
        polera = createVariableProduct(store, category, "Polera");
        polera.setBrand(createBrand(store, "Nike"));
        Attribute talla = createAttribute(store, "Talla", AttributeType.BUTTON, "S", "M", "L");
        createVariation(polera, "DEPOR-S", BigDecimal.valueOf(9990), 3, valueOf(talla, "S"));
        createVariation(polera, "DEPOR-M", BigDecimal.valueOf(9990), 3, valueOf(talla, "M"));
        ProductVariation inactive = createVariation(polera, "DEPOR-RETIRADA", BigDecimal.valueOf(9990), 3, valueOf(talla, "L"));
        inactive.setActive(false);
        addSpec(polera, "Material", "Algodón orgánico");
        addSpec(polera, "Forro", "Algodón");

        // Sin marca, sin características y sin variantes.
        taza = createProduct(store, category, "Taza", BigDecimal.valueOf(4990));
        productRepository.flush();
    }

    @Test
    @DisplayName("La tienda encuentra por marca, por característica y por SKU de una variante, sin repetir el producto")
    void theStorefrontFindsByBrandSpecAndVariantSku() throws Exception {
        for (String term : new String[]{"nike", "algodón", "depor-m", "DEPOR"}) {
            storefront("search", term)
                    .andExpect(jsonPath("$.content[*].slug").value(contains(polera.getSlug())))
                    .andExpect(jsonPath("$.totalElements").value(1));
        }
    }

    @Test
    @DisplayName("Un producto sin marca se sigue encontrando por su nombre, en la tienda y en el panel")
    void aProductWithoutABrandIsStillFoundByName() throws Exception {
        storefront("search", "taza").andExpect(jsonPath("$.content[*].slug").value(contains(taza.getSlug())));
        panel("taza").andExpect(jsonPath("$.content[*].slug").value(contains(taza.getSlug())));
    }

    @Test
    @DisplayName("El SKU de una variante inactiva se encuentra en el panel y no en la tienda")
    void anInactiveVariantIsFoundOnlyInThePanel() throws Exception {
        storefront("search", "retirada").andExpect(jsonPath("$.content").value(empty()));
        panel("retirada").andExpect(jsonPath("$.content[*].slug").value(contains(polera.getSlug())));
    }

    @Test
    @DisplayName("El panel encuentra por marca y por SKU de variante, sin repetir el producto")
    void thePanelFindsByBrandAndVariantSku() throws Exception {
        for (String term : new String[]{"NIKE", "depor-s", "depor"}) {
            panel(term)
                    .andExpect(jsonPath("$.content[*].slug").value(contains(polera.getSlug())))
                    .andExpect(jsonPath("$.totalElements").value(1));
        }
    }

    @Test
    @DisplayName("?brand= deja solo los productos de esa marca, y se combina con la búsqueda")
    void theBrandFilterKeepsOnlyItsProducts() throws Exception {
        Product zapatilla = createProduct(store, category, "Zapatilla", BigDecimal.valueOf(39990));
        zapatilla.setBrand(polera.getBrand());
        Product ajena = createProduct(store, category, "Zapatilla otra", BigDecimal.valueOf(39990));
        ajena.setBrand(createBrand(store, "Adidas"));
        productRepository.flush();

        storefront("brand", "nike").andExpect(jsonPath("$.content[*].slug")
                .value(containsInAnyOrder(polera.getSlug(), zapatilla.getSlug())));
        storefront("brand", "nike", "search", "zapatilla")
                .andExpect(jsonPath("$.content[*].slug").value(contains(zapatilla.getSlug())));
        storefront("brand", "no-existe").andExpect(jsonPath("$.content").value(empty()));
        storefront("brand", "").andExpect(jsonPath("$.totalElements").value(4));
    }

    @Test
    @DisplayName("Lo de otra tienda no aparece, aunque tenga la misma marca, característica o SKU")
    void anotherStoresProductsAreNotFound() throws Exception {
        Store other = createStore("busqueda-otra");
        Product foreign = createVariableProduct(other, createCategory(other, "Cat"), "Ajena");
        foreign.setBrand(createBrand(other, "Nike"));
        createVariation(foreign, "DEPOR-S", BigDecimal.TEN, 1);
        addSpec(foreign, "Material", "Algodón");

        for (String term : new String[]{"nike", "algodón", "depor-s"}) {
            storefront("search", term).andExpect(jsonPath("$.content[*].slug").value(contains(polera.getSlug())));
        }
        storefront("brand", "nike").andExpect(jsonPath("$.content[*].slug").value(contains(polera.getSlug())));
        panel("nike").andExpect(jsonPath("$.content[*].slug").value(contains(polera.getSlug())));
    }

    // --- fixtures ----------------------------------------------------------------------------------

    private ResultActions storefront(String... namesAndValues) throws Exception {
        var request = get("/api/v1/products").header("Host", hostHeader(store));
        for (int i = 0; i < namesAndValues.length; i += 2) {
            request.param(namesAndValues[i], namesAndValues[i + 1]);
        }
        return mockMvc.perform(request).andExpect(status().isOk());
    }

    private ResultActions panel(String term) throws Exception {
        return mockMvc.perform(get("/api/admin/products").param("search", term)
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }
}
