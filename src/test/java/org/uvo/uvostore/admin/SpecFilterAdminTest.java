package org.uvo.uvostore.admin;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Etapa 3 por rubro. La página «Filtros» del panel: qué características sirven de filtro en la tienda, y en qué orden. */
class SpecFilterAdminTest extends IntegrationTestSupport {

    @PersistenceContext
    private EntityManager entityManager;

    private Store store;
    private Category category;
    private String token;

    @BeforeEach
    void storeWithAdmin() throws Exception {
        store = createStore("filtros-panel");
        category = createCategory(store, "Cat");
        token = loginAdmin(store, createAdmin(store, "filtros-panel"));
    }

    @Test
    @DisplayName("Lista las características usadas, de la más usada a la menos, con sus productos y valores, apagadas")
    void usedSpecsAreListed() throws Exception {
        addSpec(product(), "Origen", "Chile");
        addSpec(product(), "Material", "Algodón");
        addSpec(product(), "material", "Lino");
        addSpec(product(), "Material", "algodon");
        addSpec(product(), "Ingredientes", "x".repeat(101));

        list().andExpect(jsonPath("$[*].name").value(contains("Material", "Ingredientes", "Origen")))
                .andExpect(jsonPath("$[*].key").value(contains("material", "ingredientes", "origen")))
                .andExpect(jsonPath("$[*].productsCount").value(contains(3, 1, 1)))
                // «algodon» y «Algodón» son el mismo, y un texto largo no es una opción.
                .andExpect(jsonPath("$[*].valuesCount").value(contains(2, 0, 1)))
                .andExpect(jsonPath("$[*].enabled").value(contains(false, false, false)));
    }

    @Test
    @DisplayName("Guardar reemplaza la lista: enciende, reordena y apaga, y la tienda lo ve")
    void savingReplacesTheList() throws Exception {
        for (String name : new String[]{"Material", "Origen", "Peso"}) {
            addSpec(product(), name, "Valor");
        }

        save("origen", "material").andExpect(status().isOk())
                .andExpect(jsonPath("$[*].key").value(contains("origen", "material", "peso")))
                .andExpect(jsonPath("$[*].enabled").value(contains(true, true, false)));
        reload();
        storefrontSpecs().andExpect(jsonPath("$.specs[*].name").value(contains("Origen", "Material")));

        save("peso", "origen").andExpect(status().isOk());
        reload();
        list().andExpect(jsonPath("$[*].key").value(contains("peso", "origen", "material")))
                .andExpect(jsonPath("$[*].enabled").value(contains(true, true, false)));
        storefrontSpecs().andExpect(jsonPath("$.specs[*].name").value(contains("Peso", "Origen")));

        save().andExpect(status().isOk());
        reload();
        storefrontSpecs().andExpect(jsonPath("$.specs").value(empty()));
    }

    @Test
    @DisplayName("Una que filtraba y ya nadie usa sigue en la lista, para poder apagarla; un descontinuado no cuenta")
    void anUnusedFilterStaysUntilItIsTurnedOff() throws Exception {
        Product product = product();
        addSpec(product, "Material", "Algodón");
        Product other = product();
        addSpec(other, "Origen", "Chile");
        save("material").andExpect(status().isOk());
        product.discontinue(Instant.now());
        productRepository.saveAndFlush(product);

        list().andExpect(jsonPath("$[*].key").value(contains("material", "origen")))
                .andExpect(jsonPath("$[*].productsCount").value(contains(0, 1)));
        save("material", "origen").andExpect(status().isOk());
        save("origen").andExpect(status().isOk()).andExpect(jsonPath("$[*].key").value(contains("origen")));
    }

    @Test
    @DisplayName("Más de 10, una repetida, una que nadie usa o una solo con textos largos se rechaza sin cambiar nada")
    void invalidListsAreRejected() throws Exception {
        String[] eleven = new String[11];
        Arrays.setAll(eleven, i -> "dato-" + i);
        for (String name : eleven) {
            addSpec(product(), name, "Valor");
        }
        addSpec(product(), "Ingredientes", "x".repeat(101));
        save(Arrays.copyOf(eleven, 10)).andExpect(status().isOk());

        rejected("hasta 10 características", eleven);
        rejected("repetida", "dato-1", "dato-1");
        rejected("Ningún producto tiene la característica «voltaje»", "dato-1", "voltaje");
        rejected("«Ingredientes» no sirve como filtro", "ingredientes");
        mockMvc.perform(put("/api/admin/spec-filters").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());

        reload();
        list().andExpect(jsonPath("$[?(@.enabled == true)].key").value(contains(Arrays.copyOf(eleven, 10))));
    }

    @Test
    @DisplayName("Con products.view se ven y no se cambian; sin él, tampoco se ven")
    void permissionsAreEnforced() throws Exception {
        addSpec(product(), "Material", "Algodón");

        token = loginAdmin(store, createAdminWithPermissions(store, "solo-ver", "products.view"));
        list().andExpect(jsonPath("$.length()").value(1));
        save("material").andExpect(status().isForbidden());

        token = loginAdmin(store, createAdminWithPermissions(store, "ordenes", "orders.view"));
        mockMvc.perform(get("/api/admin/spec-filters").header("Host", hostHeader(store))
                .header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Las características de otra tienda no se ven ni se pueden encender")
    void anotherStoresSpecsAreInvisible() throws Exception {
        Store other = createStore("filtros-panel-otra");
        addSpec(createProduct(other, createCategory(other, "Cat"), "Ajeno", BigDecimal.TEN), "Voltaje", "220 V");

        list().andExpect(jsonPath("$").value(empty()));
        rejected("Ningún producto", "voltaje");
    }

    // --- ayudas ------------------------------------------------------------------------------------

    private Product product() {
        return createProduct(store, category, "Producto", BigDecimal.valueOf(1000));
    }

    private ResultActions list() throws Exception {
        return mockMvc.perform(get("/api/admin/spec-filters").header("Host", hostHeader(store))
                .header("Authorization", "Bearer " + token)).andExpect(status().isOk());
    }

    private ResultActions save(String... keys) throws Exception {
        return mockMvc.perform(put("/api/admin/spec-filters").header("Host", hostHeader(store))
                .header("Authorization", "Bearer " + token).contentType("application/json")
                .content(objectMapper.writeValueAsString(Map.of("filters", keys))));
    }

    private void rejected(String message, String... keys) throws Exception {
        save(keys).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(containsString(message)));
    }

    private ResultActions storefrontSpecs() throws Exception {
        return mockMvc.perform(get("/api/v1/products/facets").header("Host", hostHeader(store))).andExpect(status().isOk());
    }

    private void reload() {
        entityManager.flush();
        entityManager.clear();
    }
}
