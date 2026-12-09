package org.uvo.uvostore.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * «Sin stock» y «bajo stock» del panel: la tarjeta «Bajo stock» del Dashboard y el filtro {@code stockStatus} de la
 * lista.
 *
 * <p>Un producto simple con «Gestionar stock» apagado se vende sin límite (un servicio, algo a pedido), y la tienda lo
 * muestra siempre disponible. El panel lo seguía contando por su stock: con 0 sumaba en «sin stock» y con 1 a 5 en
 * «Bajo stock».
 */
class AdminProductStockStatsTest extends IntegrationTestSupport {

    private Store store;
    private String token;
    private Product managedEmpty;
    private Product managedLow;

    @BeforeEach
    void storeWithFourProducts() throws Exception {
        store = createStore("stockstats");
        token = loginAdmin(store, createAdmin(store, "stockstats"));
        Category category = createCategory(store, "Cat");
        managedEmpty = withStock(createProduct(store, category, "Gestionado vacio", BigDecimal.TEN), 0, true);
        managedLow = withStock(createProduct(store, category, "Gestionado bajo", BigDecimal.TEN), 3, true);
        withStock(createProduct(store, category, "Sin gestion vacio", BigDecimal.TEN), 0, false);
        withStock(createProduct(store, category, "Sin gestion bajo", BigDecimal.TEN), 3, false);
    }

    @Test
    @DisplayName("Las cifras del Dashboard solo cuentan los productos que gestionan stock")
    void statsCountOnlyManagedStock() throws Exception {
        adminGet("/api/admin/products/stats")
                .andExpect(jsonPath("$.total").value(4))
                .andExpect(jsonPath("$.outOfStock").value(1))
                .andExpect(jsonPath("$.lowStock").value(1));
    }

    @Test
    @DisplayName("El filtro «sin stock» y «bajo stock» de la lista usa la misma regla")
    void stockStatusFilterUsesTheSameRule() throws Exception {
        adminGet("/api/admin/products?stockStatus=out")
                .andExpect(jsonPath("$.content[*].sku", contains(managedEmpty.getSku())));
        adminGet("/api/admin/products?stockStatus=low")
                .andExpect(jsonPath("$.content[*].sku", contains(managedLow.getSku())));
    }

    private Product withStock(Product product, int stock, boolean managed) {
        product.setStock(stock);
        product.setManageStock(managed);
        return productRepository.saveAndFlush(product);
    }

    private ResultActions adminGet(String path) throws Exception {
        return mockMvc.perform(get(path).header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }
}
