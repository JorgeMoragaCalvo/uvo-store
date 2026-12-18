package org.uvo.uvostore.catalog;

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
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Lo que la tienda dice del stock.
 *
 * <p>Un producto simple con «Gestionar stock» apagado se vende sin límite: el carrito no cuenta sus unidades. Pero
 * {@code inStock} miraba solo {@code stock > 0}, así que con stock 0 la tienda lo mostraba «Agotado», lo sacaba del
 * filtro «En stock» y de los relacionados, aunque se podía comprar. Y al que pide más de lo que hay, el carrito le
 * decía «Solo hay 1 disponibles» y «Solo hay 0 disponibles».
 */
class StorefrontStockTest extends IntegrationTestSupport {

    private Store store;
    private Category category;

    @BeforeEach
    void storeWithCategory() {
        store = createStore("stock");
        category = createCategory(store, "Cat");
    }

    @Test
    @DisplayName("Sin gestión de stock y con stock 0 está disponible: en la ficha, en el filtro «En stock» y en relacionados")
    void unmanagedStockIsAlwaysInStock() throws Exception {
        Product anchor = createProduct(store, category, "Ancla", BigDecimal.valueOf(1000));
        Product unmanaged = withStock(createProduct(store, category, "Sin gestion", BigDecimal.valueOf(1000)), 0, false);

        mockMvc.perform(get("/api/v1/products/" + unmanaged.getSlug()).header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inStock").value(true));
        mockMvc.perform(get("/api/v1/products").param("in_stock", "true").header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].slug", hasItem(unmanaged.getSlug())));
        mockMvc.perform(get("/api/v1/products/" + anchor.getSlug() + "/related").header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].slug", hasItem(unmanaged.getSlug())));
    }

    @Test
    @DisplayName("Con gestión de stock y stock 0 está agotado y no sale en el filtro «En stock»")
    void managedStockAtZeroIsOutOfStock() throws Exception {
        Product soldOut = withStock(createProduct(store, category, "Agotado", BigDecimal.valueOf(1000)), 0, true);

        mockMvc.perform(get("/api/v1/products/" + soldOut.getSlug()).header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inStock").value(false));
        mockMvc.perform(get("/api/v1/products").param("in_stock", "true").header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].slug", not(hasItem(soldOut.getSlug()))));
    }

    // Etapa 3 por rubro. El filtro dejaba pasar todo producto con variantes, aunque su tarjeta dijera «Agotado».
    @Test
    @DisplayName("Con variantes, sale en «En stock» solo si una variante activa tiene unidades")
    void aVariableProductNeedsAnActiveVariantWithUnits() throws Exception {
        Product soldOut = createVariableProduct(store, category, "Agotada");
        createVariation(soldOut, "AGO-" + nextSeq(), BigDecimal.valueOf(1000), 0);
        createVariation(soldOut, "AGO-" + nextSeq(), BigDecimal.valueOf(1000), 5).setActive(false);
        Product available = createVariableProduct(store, category, "Disponible");
        createVariation(available, "DIS-" + nextSeq(), BigDecimal.valueOf(1000), 0);
        createVariation(available, "DIS-" + nextSeq(), BigDecimal.valueOf(1000), 2);
        productRepository.flush();

        mockMvc.perform(get("/api/v1/products").param("in_stock", "true").header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].slug", contains(available.getSlug())));
    }

    @Test
    @DisplayName("El carrito dice «Solo queda 1 disponible» en singular y «Producto agotado» sin unidades")
    void insufficientStockMessages() throws Exception {
        Product lastOne = withStock(createProduct(store, category, "Ultimo", BigDecimal.valueOf(1000)), 1, true);
        Product soldOut = withStock(createProduct(store, category, "Agotado", BigDecimal.valueOf(1000)), 0, true);

        validateCart(lastOne, 2)
                .andExpect(jsonPath("$.errors['items.0']").value("Stock insuficiente. Solo queda 1 disponible"));
        validateCart(soldOut, 1)
                .andExpect(jsonPath("$.errors['items.0']").value("Producto agotado"));
    }

    private Product withStock(Product product, int stock, boolean managed) {
        product.setStock(stock);
        product.setManageStock(managed);
        return productRepository.saveAndFlush(product);
    }

    private ResultActions validateCart(Product product, int quantity) throws Exception {
        String body = """
                {"items":[{"id":%d,"type":"product","quantity":%d}]}
                """.formatted(product.getId(), quantity);
        return mockMvc.perform(post("/api/v1/cart/validate")
                        .header("Host", hostHeader(store))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false));
    }
}
