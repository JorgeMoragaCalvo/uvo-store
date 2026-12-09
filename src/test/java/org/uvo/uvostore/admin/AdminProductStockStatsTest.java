package org.uvo.uvostore.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.ProductVariationRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * «Sin stock» y «bajo stock» del panel: la tarjeta «Bajo stock» del Dashboard y el filtro {@code stockStatus} de la
 * lista. Cuentan productos, no variantes.
 *
 * <ul>
 *   <li>Un simple con «Gestionar stock» apagado se vende sin límite (un servicio, algo a pedido), y la tienda lo muestra
 *       siempre disponible. El panel lo seguía contando por su stock.</li>
 *   <li>Un producto con variantes no contaba nunca: solo se miraban los simples. Ahora está «bajo stock» si alguna
 *       variante activa tiene de 1 a 5 unidades, y «sin stock» si ninguna tiene unidades.</li>
 * </ul>
 */
class AdminProductStockStatsTest extends IntegrationTestSupport {

    @Autowired
    private ProductVariationRepository variationRepository;

    private Store store;
    private String token;
    private Category category;
    private Product managedEmpty;
    private Product managedLow;
    private Product variableEmpty;
    private Product variableLow;

    @BeforeEach
    void storeWithProducts() throws Exception {
        store = createStore("stockstats");
        token = loginAdmin(store, createAdmin(store, "stockstats"));
        category = createCategory(store, "Cat");

        managedEmpty = simple("Gestionado vacio", 0, true);
        managedLow = simple("Gestionado bajo", 3, true);
        simple("Sin gestion vacio", 0, false);
        simple("Sin gestion bajo", 3, false);

        // Una talla con pocas unidades basta para «bajo stock», aunque otra tenga de sobra.
        variableLow = variable("Polera");
        variation(variableLow, 3, true);
        variation(variableLow, 20, true);
        // Todas sus variantes activas en 0: la tienda lo muestra «Agotado».
        variableEmpty = variable("Poleron");
        variation(variableEmpty, 0, true);
        variation(variableEmpty, 0, true);
        // Una variante desactivada no cuenta, ni para «bajo stock» ni para dejarlo con unidades.
        Product withInactiveLow = variable("Gorro");
        variation(withInactiveLow, 2, false);
        variation(withInactiveLow, 20, true);
        // Recién creado, todavía sin variantes: no está agotado, está a medio armar.
        variable("Sin variantes");
    }

    @Test
    @DisplayName("Las cifras del Dashboard cuentan los simples que gestionan stock y los productos con variantes")
    void statsCountManagedSimplesAndVariableProducts() throws Exception {
        adminGet("/api/admin/products/stats")
                .andExpect(jsonPath("$.total").value(8))
                .andExpect(jsonPath("$.outOfStock").value(2))
                .andExpect(jsonPath("$.lowStock").value(2));
    }

    @Test
    @DisplayName("El filtro «sin stock» y «bajo stock» de la lista usa la misma regla")
    void stockStatusFilterUsesTheSameRule() throws Exception {
        adminGet("/api/admin/products?stockStatus=out")
                .andExpect(jsonPath("$.content[*].id",
                        containsInAnyOrder(managedEmpty.getId().intValue(), variableEmpty.getId().intValue())));
        adminGet("/api/admin/products?stockStatus=low")
                .andExpect(jsonPath("$.content[*].id",
                        containsInAnyOrder(managedLow.getId().intValue(), variableLow.getId().intValue())));
    }

    private Product simple(String name, int stock, boolean managed) {
        Product product = createProduct(store, category, name, BigDecimal.TEN);
        product.setStock(stock);
        product.setManageStock(managed);
        return productRepository.saveAndFlush(product);
    }

    private Product variable(String name) {
        Product product = createProduct(store, category, name, BigDecimal.TEN);
        product.setProductType(ProductType.VARIABLE);
        // El padre de un variable no gestiona stock: lo llevan sus variantes (CartServiceImpl).
        product.setManageStock(false);
        product.setStock(0);
        return productRepository.saveAndFlush(product);
    }

    private void variation(Product product, int stock, boolean active) {
        ProductVariation variation = new ProductVariation();
        variation.setStore(store);
        variation.setProduct(product);
        variation.setSku("VAR-" + nextSeq());
        variation.setPrice(BigDecimal.TEN);
        variation.setStock(stock);
        variation.setActive(active);
        variationRepository.saveAndFlush(variation);
    }

    private ResultActions adminGet(String path) throws Exception {
        return mockMvc.perform(get(path).header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }
}
