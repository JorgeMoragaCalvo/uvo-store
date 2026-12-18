package org.uvo.uvostore.admin;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Brand;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Etapa 2 por rubro. La marca y las características en el formulario del producto. Las características llegan en un solo
 * campo, como JSON: con un campo por dato, el formulario pasaría de las 50 partes que acepta Tomcat.
 */
class ProductSpecsTest extends IntegrationTestSupport {

    @PersistenceContext
    private EntityManager entityManager;

    private Store store;
    private String token;

    @BeforeEach
    void storeWithAdmin() throws Exception {
        store = createStore("specs");
        token = loginAdmin(store, createAdmin(store, "specs"));
    }

    @Test
    @DisplayName("Un producto se crea con su marca y sus características, en orden, y así las ve la tienda")
    void aProductIsCreatedWithItsBrandAndSpecs() throws Exception {
        Brand nike = createBrand(store, "Nike");
        Map<String, String> fields = fields("Polera tecnica");
        fields.put("brandId", String.valueOf(nike.getId()));
        fields.put("specs", specs(" Origen ", "Chile", "Material", "Algodón", "Cuidados", "Lavar a 30°.\r\nNo planchar."));

        save(null, fields)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value("polera-tecnica"))
                .andExpect(jsonPath("$.brand.id").value(nike.getId()));
        reload();

        mockMvc.perform(get("/api/v1/products/polera-tecnica").header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.brand.name").value("Nike"))
                .andExpect(jsonPath("$.brand.slug").value("nike"))
                .andExpect(jsonPath("$.specs[*].name").value(contains("Origen", "Material", "Cuidados")))
                .andExpect(jsonPath("$.specs[*].value").value(contains("Chile", "Algodón", "Lavar a 30°.\nNo planchar.")));
    }

    @Test
    @DisplayName("Un producto con variantes también lleva marca y características")
    void aVariableProductHasBrandAndSpecsToo() throws Exception {
        Map<String, String> fields = fields("Polera con tallas");
        fields.put("productType", "variable");
        fields.put("brandId", String.valueOf(createBrand(store, "Puma").getId()));
        fields.put("specs", specs("Material", "Lino"));

        save(null, fields)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productType").value("variable"))
                .andExpect(jsonPath("$.brand.name").value("Puma"))
                .andExpect(jsonPath("$.specs[0].value").value("Lino"));
    }

    @Test
    @DisplayName("Guardar reemplaza las características; sin el campo se conservan y una lista vacía las borra")
    void savingReplacesKeepsOrClearsTheSpecs() throws Exception {
        Product product = product();
        addSpec(product, "Material", "Algodón");
        addSpec(product, "Origen", "Chile");

        save(product, with("specs", specs("Origen", "Perú", "Material", "Algodón", "Peso", "200 g")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.specs[*].name").value(contains("Origen", "Material", "Peso")));
        reload();
        assertThat(specRows(product)).containsExactly("Origen=Perú", "Material=Algodón", "Peso=200 g");

        save(product, fields("Mismo")).andExpect(status().isOk());
        reload();
        assertThat(specRows(product)).hasSize(3);

        save(product, with("specs", "[]")).andExpect(status().isOk()).andExpect(jsonPath("$.specs").value(empty()));
        reload();
        assertThat(specRows(product)).isEmpty();
    }

    @Test
    @DisplayName("Sin brandId el producto queda sin marca, como con la categoría")
    void withoutABrandIdTheProductHasNoBrand() throws Exception {
        Product product = product();
        product.setBrand(createBrand(store, "Nike"));
        productRepository.saveAndFlush(product);

        save(product, with("brandId", "")).andExpect(status().isOk()).andExpect(jsonPath("$.brand").value(nullValue()));
    }

    @Test
    @DisplayName("Un nombre puede repetirse con otro valor; la misma pareja no, ni con otras mayúsculas o tildes")
    void aNameMayRepeatWithAnotherValue() throws Exception {
        Product product = product();

        save(product, with("specs", specs("Tipo de piel", "Seca", "Tipo de piel", "Mixta")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.specs.length()").value(2));
        save(product, with("specs", specs("Material", "Algodón", "material", "ALGODÓN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("La característica «material: ALGODÓN» está repetida."));
        // Etapa 3: en el filtro de la tienda serían la misma opción.
        save(product, with("specs", specs("Material", "Algodón", "Matérial", "algodon")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("La característica «Matérial: algodon» está repetida."));
        save(product, with("specs", specs("Eficiencia", "A", "Eficiencia", "A+++"))).andExpect(status().isOk());
    }

    @Test
    @DisplayName("Lo incompleto, lo demasiado largo y lo ilegible se rechazan con un mensaje claro y sin cambiar nada")
    void invalidSpecsAreRejected() throws Exception {
        Product product = product();
        addSpec(product, "Material", "Algodón");
        String name = product.getName();

        rejected(product, specs("Material", " "), "Indica el valor de la característica «Material».");
        rejected(product, specs("", "Algodón"), "Indica el nombre de la característica «Algodón»");
        rejected(product, specs("", ""), "Hay una característica vacía");
        rejected(product, "[null]", "Hay una característica vacía");
        rejected(product, specs("x".repeat(61), "Algodón"), "hasta 60 caracteres");
        rejected(product, specs("Ingredientes", "x".repeat(2001)), "hasta 2000 caracteres");
        rejected(product, specs(many(31)), "hasta 30 características");
        rejected(product, "Material: Algodón", "No se pudieron leer las características");

        assertThat(product.getName()).isEqualTo(name);
        assertThat(product.getSpecs()).hasSize(1);
    }

    @Test
    @DisplayName("Caben 30 características y un valor de 2000 caracteres, como una lista de ingredientes")
    void theLimitsAreAccepted() throws Exception {
        Product product = product();

        save(product, with("specs", specs(many(30)))).andExpect(status().isOk());
        save(product, with("specs", specs("Ingredientes", "ñ".repeat(2000)))).andExpect(status().isOk());
        reload();

        assertThat(specRows(product)).containsExactly("Ingredientes=" + "ñ".repeat(2000));
    }

    @Test
    @DisplayName("La marca de otra tienda, o una que no existe, es un 404 y no cambia el producto")
    void anotherStoresBrandIsNotFound() throws Exception {
        Product product = product();
        Brand foreign = createBrand(createStore("specs-otra"), "Ajena");

        save(product, with("brandId", String.valueOf(foreign.getId()))).andExpect(status().isNotFound());
        save(product, with("brandId", "999999999")).andExpect(status().isNotFound());

        assertThat(product.getBrand()).isNull();
    }

    @Test
    @DisplayName("Se sugieren los nombres ya usados en la tienda, del más usado al menos, y no los de otra")
    void usedNamesAreSuggested() throws Exception {
        Product first = product();
        Product second = product();
        addSpec(first, "Origen", "Chile");
        addSpec(first, "Material", "Algodón");
        addSpec(second, "Material", "Lino");
        Store other = createStore("specs-otra");
        addSpec(createProduct(other, createCategory(other, "Cat"), "Ajeno", BigDecimal.TEN), "Voltaje", "220 V");

        mockMvc.perform(get("/api/admin/products/spec-names")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(contains("Material", "Origen")));
    }

    @Test
    @DisplayName("Eliminar el producto se lleva sus características, no su marca")
    void deletingTheProductDeletesItsSpecs() throws Exception {
        Product product = product();
        Brand nike = createBrand(store, "Nike");
        product.setBrand(nike);
        addSpec(product, "Material", "Algodón");

        mockMvc.perform(delete("/api/admin/products/" + product.getId())
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("DELETED"));
        reload();

        assertThat(specRows(product)).isEmpty();
        assertThat(brandRepository.findById(nike.getId())).isPresent();
    }

    // --- fixtures ----------------------------------------------------------------------------------

    private Product product() {
        return createProduct(store, createCategory(store, "Cat"), "Producto", BigDecimal.valueOf(9990));
    }

    private void rejected(Product product, String specs, String message) throws Exception {
        save(product, with("specs", specs))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString(message)));
    }

    private Map<String, String> with(String key, String value) {
        Map<String, String> fields = fields("Nombre del formulario");
        fields.put(key, value);
        return fields;
    }

    private Map<String, String> fields(String name) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("productType", "simple");
        fields.put("name", name);
        fields.put("active", "true");
        fields.put("isFeatured", "false");
        fields.put("isNew", "false");
        fields.put("sortOrder", "0");
        fields.put("isOnSale", "false");
        fields.put("sku", "SPEC-" + nextSeq());
        fields.put("price", "9990");
        fields.put("stock", "5");
        return fields;
    }

    /** Crea ({@code product} nulo) o actualiza, con el mismo multipart del panel. */
    private ResultActions save(Product product, Map<String, String> fields) throws Exception {
        var request = multipart("/api/admin/products" + (product == null ? "" : "/" + product.getId()));
        if (product != null) {
            request.with(req -> {
                req.setMethod("PUT");
                return req;
            });
        }
        fields.forEach((key, value) -> request.param(key, value));
        return mockMvc.perform(request.header("Host", hostHeader(store)).header("Authorization", "Bearer " + token));
    }

    /** Nombre, valor, nombre, valor… → el JSON que manda el formulario. */
    private String specs(String... namesAndValues) throws Exception {
        List<Map<String, String>> rows = new ArrayList<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            Map<String, String> row = new HashMap<>();
            row.put("name", namesAndValues[i]);
            row.put("value", namesAndValues[i + 1]);
            rows.add(row);
        }
        return objectMapper.writeValueAsString(rows);
    }

    private static String[] many(int count) {
        String[] pairs = new String[count * 2];
        for (int i = 0; i < count; i++) {
            pairs[2 * i] = "Dato " + i;
            pairs[2 * i + 1] = "Valor " + i;
        }
        return pairs;
    }

    private void reload() {
        entityManager.flush();
        entityManager.clear();
    }

    private List<String> specRows(Product product) {
        return jdbcTemplate.queryForList("SELECT name || '=' || value FROM product_specs WHERE product_id = ? "
                + "ORDER BY sort_order", String.class, product.getId());
    }
}
