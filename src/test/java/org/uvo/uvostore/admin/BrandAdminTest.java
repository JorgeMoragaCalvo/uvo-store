package org.uvo.uvostore.admin;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.uvo.uvostore.entity.catalog.Brand;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Etapa 2 por rubro. Las marcas desde el panel: crear, renombrar, eliminar y lo que explica cada rechazo. */
class BrandAdminTest extends IntegrationTestSupport {

    @PersistenceContext
    private EntityManager entityManager;

    private Store store;
    private String token;

    @BeforeEach
    void storeWithAdmin() throws Exception {
        store = createStore("marcas");
        token = loginAdmin(store, createAdmin(store, "marcas"));
    }

    @Test
    @DisplayName("Crear una marca la deja en la lista, con su slug sin tildes y sin productos")
    void aNewBrandIsListed() throws Exception {
        create("  L'Oréal París ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("L'Oréal París"))
                .andExpect(jsonPath("$.slug").value("l-oreal-paris"))
                .andExpect(jsonPath("$.productsCount").value(0));

        mockMvc.perform(auth(get("/api/admin/brands")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name").value(contains("L'Oréal París")));
    }

    @Test
    @DisplayName("Una marca repetida, vacía, sin letras o demasiado larga es un 400 con un mensaje claro")
    void invalidBrandsAreRejected() throws Exception {
        createBrand(store, "Nike");

        create("NIKE")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Ya existe la marca «Nike»."));
        create("   ")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Indica el nombre de la marca."));
        mockMvc.perform(auth(post("/api/admin/brands")).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        create("¡¡!!")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("letras o números")));
        create("x".repeat(81))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("hasta 80 caracteres")));
    }

    @Test
    @DisplayName("Renombrar cambia el slug, y no puede tomar el nombre de otra; cambiar solo mayúsculas sí se puede")
    void renamingChangesTheSlug() throws Exception {
        Brand typo = createBrand(store, "Nkie");
        createBrand(store, "Adidas");
        product(typo);

        rename(typo, "Nike")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value("nike"))
                .andExpect(jsonPath("$.productsCount").value(1));
        rename(typo, "NIKE").andExpect(status().isOk()).andExpect(jsonPath("$.name").value("NIKE"));
        rename(typo, "adidas")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Ya existe la marca «Adidas»."));

        assertThat(typo.getName()).isEqualTo("NIKE");
    }

    @Test
    @DisplayName("Una marca en uso no se elimina, aunque solo la usen descontinuados; sin uso se elimina")
    void aBrandInUseIsNotDeleted() throws Exception {
        Brand nike = createBrand(store, "Nike");
        Product active = product(nike);
        Product discontinued = product(nike);
        discontinued.discontinue(Instant.now());
        productRepository.saveAndFlush(discontinued);

        mockMvc.perform(auth(delete("/api/admin/brands/" + nike.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("La marca «Nike» la usan 2 productos (1 descontinuado): no se "
                        + "puede eliminar. Quítala antes de esos productos."));

        active.setBrand(null);
        productRepository.saveAndFlush(active);
        mockMvc.perform(auth(delete("/api/admin/brands/" + nike.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("la usa 1 producto (1 descontinuado)")));

        discontinued.setBrand(null);
        productRepository.saveAndFlush(discontinued);
        mockMvc.perform(auth(delete("/api/admin/brands/" + nike.getId()))).andExpect(status().isOk());
        entityManager.flush();
        assertThat(brandRepository.findById(nike.getId())).isEmpty();
    }

    @Test
    @DisplayName("La lista cuenta los productos de cada marca")
    void theListCountsTheProductsOfEachBrand() throws Exception {
        Brand adidas = createBrand(store, "Adidas");
        createBrand(store, "Puma");
        product(adidas);
        product(adidas);

        mockMvc.perform(auth(get("/api/admin/brands")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name").value(contains("Adidas", "Puma")))
                .andExpect(jsonPath("$[*].productsCount").value(contains(2, 0)));
    }

    @Test
    @DisplayName("La marca de otra tienda no se lista, no se edita y no impide usar el mismo nombre")
    void anotherStoresBrandIsNotFound() throws Exception {
        Brand foreign = createBrand(createStore("marcas-otra"), "Nike");

        mockMvc.perform(auth(get("/api/admin/brands")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        rename(foreign, "Mía").andExpect(status().isNotFound());
        mockMvc.perform(auth(delete("/api/admin/brands/" + foreign.getId()))).andExpect(status().isNotFound());
        create("Nike").andExpect(status().isOk());
    }

    @Test
    @DisplayName("Con products.view se listan; crear, renombrar y eliminar exigen products.manage")
    void viewersCanOnlyList() throws Exception {
        Brand nike = createBrand(store, "Nike");
        token = loginAdmin(store, createAdminWithPermissions(store, "lector", "products.view"));

        mockMvc.perform(auth(get("/api/admin/brands"))).andExpect(status().isOk());
        create("Puma").andExpect(status().isForbidden());
        rename(nike, "Puma").andExpect(status().isForbidden());
        mockMvc.perform(auth(delete("/api/admin/brands/" + nike.getId()))).andExpect(status().isForbidden());
    }

    // --- fixtures ----------------------------------------------------------------------------------

    private Product product(Brand brand) {
        Category category = createCategory(store, "Cat");
        Product product = createProduct(store, category, "Zapatilla", BigDecimal.valueOf(39990));
        product.setBrand(brand);
        return productRepository.saveAndFlush(product);
    }

    private ResultActions create(String name) throws Exception {
        return mockMvc.perform(auth(post("/api/admin/brands")).contentType("application/json").content(body(name)));
    }

    private ResultActions rename(Brand brand, String name) throws Exception {
        return mockMvc.perform(auth(put("/api/admin/brands/" + brand.getId()))
                .contentType("application/json").content(body(name)));
    }

    private static String body(String name) {
        return "{\"name\":\"" + name + "\"}";
    }

    private <T extends AbstractMockHttpServletRequestBuilder<?>> T auth(T request) {
        request.header("Host", hostHeader(store)).header("Authorization", "Bearer " + token);
        return request;
    }
}
