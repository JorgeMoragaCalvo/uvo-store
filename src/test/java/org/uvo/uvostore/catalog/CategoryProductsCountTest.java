package org.uvo.uvostore.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * La columna «Productos» de Categorías mostraba 0 en todas: salía de categories.products_count, un contador
 * que ningún código mantenía (V39 lo borra). Ahora se cuenta al leer.
 */
class CategoryProductsCountTest extends IntegrationTestSupport {

    @Test
    @DisplayName("El panel cuenta todos los productos asignados directamente; la padre no suma los de sus hijas")
    void thePanelCountsEveryProductDirectlyInTheCategory() throws Exception {
        Fixture fixture = fixture("cat-count");
        // La misma estructura en otra tienda no debe sumar nada.
        fixture("cat-count-otra");
        String token = loginAdmin(fixture.store, createAdmin(fixture.store, "cat-count"));

        String body = mockMvc.perform(get("/api/admin/categories")
                        .header("Host", hostHeader(fixture.store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode list = objectMapper.readTree(body);
        assertThat(countOf(list, fixture.parent)).isEqualTo(3);
        assertThat(countOf(list, fixture.child)).isEqualTo(1);
        assertThat(countOf(list, fixture.empty)).isZero();

        mockMvc.perform(get("/api/admin/categories/" + fixture.parent.getId())
                        .header("Host", hostHeader(fixture.store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productsCount").value(3));
    }

    @Test
    @DisplayName("La API pública cuenta solo los productos activos")
    void thePublicApiCountsOnlyActiveProducts() throws Exception {
        Fixture fixture = fixture("cat-count-pub");

        String body = mockMvc.perform(get("/api/v1/categories")
                        .header("Host", hostHeader(fixture.store)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(countOf(objectMapper.readTree(body), fixture.parent)).isEqualTo(2);

        mockMvc.perform(get("/api/v1/categories/" + fixture.parent.getSlug())
                        .header("Host", hostHeader(fixture.store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productsCount").value(2));
    }

    // --- fixtures ----------------------------------------------------------------------------------

    private record Fixture(Store store, Category parent, Category child, Category empty) {
    }

    // Padre: 2 activos y 1 inactivo. Hija: 1 activo. Vacía: nada.
    private Fixture fixture(String slugPrefix) {
        Store store = createStore(slugPrefix);
        Category parent = createCategory(store, "Padre");
        Category child = createCategory(store, "Hija");
        child.setParent(parent);
        child = categoryRepository.save(child);
        Category empty = createCategory(store, "Vacia");

        createProduct(store, parent, "Activo", BigDecimal.TEN);
        createProduct(store, parent, "Activo", BigDecimal.TEN);
        Product inactive = createProduct(store, parent, "Inactivo", BigDecimal.TEN);
        inactive.setActive(false);
        productRepository.save(inactive);
        createProduct(store, child, "En la hija", BigDecimal.TEN);
        return new Fixture(store, parent, child, empty);
    }

    private static long countOf(JsonNode list, Category category) {
        for (JsonNode node : list) {
            if (node.get("id").asLong() == category.getId()) {
                return node.get("productsCount").asLong();
            }
        }
        throw new AssertionError("La categoría " + category.getId() + " no está en la respuesta");
    }
}
