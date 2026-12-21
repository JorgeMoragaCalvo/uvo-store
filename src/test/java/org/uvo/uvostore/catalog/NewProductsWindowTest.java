package org.uvo.uvostore.catalog;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.settings.StoreSettings;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.StoreSettingsRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * «Productos nuevos» del home ({@code GET /api/v1/products?is_new=true}): los creados en los últimos «Días como nuevo»
 * días de la tienda.
 *
 * <p>Antes se filtraba por la columna {@code is_new}, que el formulario del panel siempre guardaba en falso y UvoPOS no
 * marca: la sección no aparecía nunca, y el número de días del panel se guardaba sin que nadie lo leyera.
 */
class NewProductsWindowTest extends IntegrationTestSupport {

    @Autowired
    private StoreSettingsRepository storeSettingsRepository;

    private Store store;
    private Category category;

    @BeforeEach
    void storeWithCategory() {
        store = createStore("nuevos");
        category = createCategory(store, "Cat");
    }

    @Test
    @DisplayName("Son nuevos los creados dentro de los días de la tienda, y no se mezclan los de otra tienda")
    void productsCreatedWithinTheWindowAreNew() throws Exception {
        newProductsDays(store, 30);
        Product fresh = product("Recien creado");
        Product tenDays = createdDaysAgo(product("Hace diez dias"), 10);
        createdDaysAgo(product("Hace cuarenta dias"), 40);
        Store neighbour = createStore("nuevos-vecina");
        createProduct(neighbour, createCategory(neighbour, "Cat"), "Vecino", BigDecimal.TEN);

        newProducts().andExpect(jsonPath("$.content[*].slug", containsInAnyOrder(fresh.getSlug(), tenDays.getSlug())));
    }

    @Test
    @DisplayName("Con menos días, un producto de hace diez días deja de ser nuevo")
    void fewerDaysShrinkTheWindow() throws Exception {
        newProductsDays(store, 5);
        Product fresh = product("Recien creado");
        createdDaysAgo(product("Hace diez dias"), 10);

        newProducts().andExpect(jsonPath("$.content[*].slug", containsInAnyOrder(fresh.getSlug())));
    }

    @Test
    @DisplayName("Con 0 días no hay productos nuevos, y la tienda oculta la sección")
    void zeroDaysMeansNoNewProducts() throws Exception {
        newProductsDays(store, 0);
        product("Recien creado");

        newProducts().andExpect(jsonPath("$.content").isEmpty());
    }

    @Test
    @DisplayName("La marca is_new ya no decide, y una tienda sin ajustes guardados usa 30 días")
    void theOldFlagNoLongerDecidesAndTheDefaultIsThirtyDays() throws Exception {
        Product marked = product("Marcado nuevo");
        marked.setNew(true);
        productRepository.saveAndFlush(marked);
        createdDaysAgo(marked, 40);
        Product tenDays = createdDaysAgo(product("Hace diez dias"), 10);

        newProducts().andExpect(jsonPath("$.content[*].slug", containsInAnyOrder(tenDays.getSlug())));
    }

    private Product product(String name) {
        return createProduct(store, category, name, BigDecimal.TEN);
    }

    /** {@code createdAt} lo pone {@code @CreationTimestamp} al insertar, así que se corre con SQL. */
    private Product createdDaysAgo(Product product, int days) {
        jdbcTemplate.update("UPDATE products SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(days, ChronoUnit.DAYS)), product.getId());
        return product;
    }

    private void newProductsDays(Store target, int days) {
        StoreSettings settings = new StoreSettings();
        settings.setStore(target);
        settings.setNewProductsDays(days);
        storeSettingsRepository.save(settings);
    }

    private ResultActions newProducts() throws Exception {
        return mockMvc.perform(get("/api/v1/products").param("is_new", "true").header("Host", hostHeader(store)))
                .andExpect(status().isOk());
    }
}
