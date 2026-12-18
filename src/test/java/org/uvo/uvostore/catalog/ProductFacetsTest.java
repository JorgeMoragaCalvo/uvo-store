package org.uvo.uvostore.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.Brand;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.SpecFilter;
import org.uvo.uvostore.entity.catalog.SpecKeys;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.SpecFilterRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Etapa 3 por rubro. Los conteos junto a cada opción de los filtros. La propiedad que importa: el número de una opción es
 * la cantidad de productos que salen al marcarla.
 */
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class ProductFacetsTest extends IntegrationTestSupport {

    private static final BigDecimal PRICE = BigDecimal.valueOf(9990);

    @Autowired
    private SpecFilterRepository specFilterRepository;
    @Autowired
    private EntityManager entityManager;

    private Store store;
    private Category category;
    private Attribute talla;
    private Attribute color;

    @BeforeEach
    void storeWithAttributes() {
        store = createStore("conteos");
        category = createCategory(store, "Ropa");
        talla = createAttribute(store, "Talla", AttributeType.BUTTON, "S", "M", "L");
        color = createAttribute(store, "Color", AttributeType.SWATCH, "Rojo=#d32f2f", "Azul=#1565c0");
    }

    @Test
    @DisplayName("Cada opción trae cuántos productos tiene, sin repetir el que la tiene en varias variantes")
    void eachOptionCountsItsProductsOnce() throws Exception {
        enableFilters(store, "Material");
        Product polera = shirt("Polera", "Nike");
        variant(polera, "Rojo", "S", 3);
        variant(polera, "Rojo", "M", 3);
        variant(polera, "Azul", "M", 0);
        addSpec(polera, "Material", "Algodón");
        Product poleron = shirt("Poleron", "Adidas");
        variant(poleron, "Rojo", "L", 3);
        addSpec(poleron, "Material", "Algodón");
        addSpec(poleron, "Modo de uso", "Lavar a mano");
        simple("Sin nada");

        JsonNode facets = facets();

        assertThat(options(facets.get("brands"))).containsExactly("Adidas=1", "Nike=1");
        // Los atributos por nombre y sus valores en el orden del comerciante.
        assertThat(groupNames(facets.get("attributes"))).containsExactly("Color", "Talla");
        assertThat(group(facets, "attributes", "color")).containsExactly("Rojo=2", "Azul=1");
        assertThat(group(facets, "attributes", "talla")).containsExactly("S=1", "M=1", "L=1");
        assertThat(facets.at("/attributes/0/type").asText()).isEqualTo("swatch");
        assertThat(facets.at("/attributes/0/options/0/colorHex").asText()).isEqualTo("#d32f2f");
        // «Modo de uso» no está entre los filtros de la tienda.
        assertThat(groupNames(facets.get("specs"))).containsExactly("Material");
        assertThat(group(facets, "specs", "material")).containsExactly("Algodón=2");
    }

    @Test
    @DisplayName("Un filtro se cuenta sin sí mismo, y los demás con él: con Nike marcada se ve cuántos hay de Adidas")
    void aFacetIgnoresItsOwnSelection() throws Exception {
        enableFilters(store, "Material");
        Product nike = shirt("Nike", "Nike");
        variant(nike, "Rojo", "M", 3);
        addSpec(nike, "Material", "Algodón");
        Product adidas = shirt("Adidas", "Adidas");
        variant(adidas, "Azul", "M", 3);
        addSpec(adidas, "Material", "Lino");

        JsonNode facets = facets("brand", "nike");

        assertThat(options(facets.get("brands"))).containsExactly("Adidas=1", "Nike=1");
        assertThat(group(facets, "attributes", "color")).containsExactly("Rojo=1");
        assertThat(group(facets, "attributes", "talla")).containsExactly("M=1");
        assertThat(group(facets, "specs", "material")).containsExactly("Algodón=1");

        JsonNode bySpec = facets("spec", "material:lino");
        assertThat(options(bySpec.get("brands"))).containsExactly("Adidas=1");
        assertThat(group(bySpec, "specs", "material")).containsExactly("Algodón=1", "Lino=1");
    }

    @Test
    @DisplayName("El número de una talla es el de productos con esa talla en una variante del color marcado")
    void attributeCountsComeFromTheSameVariant() throws Exception {
        Product polera = shirt("Polera", null);
        variant(polera, "Azul", "S", 3);
        variant(polera, "Rojo", "M", 3);
        variant(polera, "Azul", "L", 0);

        JsonNode blue = facets("attr", "color:azul");
        assertThat(group(blue, "attributes", "talla")).containsExactly("S=1", "L=1");
        assertThat(group(blue, "attributes", "color")).containsExactly("Rojo=1", "Azul=1");

        JsonNode blueInStock = facets("attr", "color:azul", "in_stock", "true");
        assertThat(group(blueInStock, "attributes", "talla")).containsExactly("S=1");
    }

    @Test
    @DisplayName("El número de cada opción es el de productos que salen al marcarla, en todas las combinaciones")
    void everyCountMatchesTheListing() throws Exception {
        enableFilters(store, "Material", "Origen");
        String[] brands = {"Nike", "Adidas", null};
        String[] colors = {"Rojo", "Azul"};
        String[] sizes = {"S", "M", "L"};
        for (int i = 0; i < 12; i++) {
            Product product = shirt("Producto", brands[i % 3]);
            for (int v = 0; v <= i % 3; v++) {
                ProductVariation variation = variant(product, colors[(i + v) % 2], sizes[(i + 2 * v) % 3], (i + v) % 4);
                if ((i + v) % 5 == 0) {
                    variation.setCompareAtPrice(BigDecimal.valueOf(14990));
                }
                variation.setActive((i + v) % 7 != 3);
            }
            addSpec(product, "Material", i % 2 == 0 ? "Algodón" : "Lino");
            if (i % 4 == 0) {
                addSpec(product, "Origen", "Chile");
            }
        }
        productRepository.flush();

        String[][] selections = {
                {}, {"in_stock", "true"}, {"on_sale", "true"}, {"in_stock", "true", "on_sale", "true"},
                {"brand", "nike"}, {"attr", "talla:m"}, {"attr", "talla:m", "attr", "color:azul"},
                {"attr", "talla:m", "attr", "talla:s", "in_stock", "true"},
                {"spec", "material:lino", "attr", "color:rojo", "on_sale", "true"},
                {"brand", "nike", "brand", "adidas", "spec", "material:algodon", "spec", "origen:chile"},
                {"search", "producto", "category", category.getSlug(), "attr", "talla:l"}};
        int compared = 0;
        for (String[] selection : selections) {
            JsonNode facets = facets(selection);
            compared += compareWithListing(facets.get("brands"), "brand", "", selection);
            for (JsonNode group : facets.get("attributes")) {
                compared += compareWithListing(group.get("options"), "attr", group.get("key").asText() + ":", selection);
            }
            for (JsonNode group : facets.get("specs")) {
                compared += compareWithListing(group.get("options"), "spec", group.get("key").asText() + ":", selection);
            }
        }
        assertThat(compared).isGreaterThan(60);
    }

    @Test
    @DisplayName("Una opción marcada siempre viene, aunque quede en 0 o su característica ya no sea un filtro")
    void aSelectedOptionIsAlwaysReturned() throws Exception {
        Product nike = shirt("Nike", "Nike");
        variant(nike, "Rojo", "M", 3);
        addSpec(nike, "Material", "Algodón");
        Product adidas = shirt("Adidas", "Adidas");
        variant(adidas, "Azul", "S", 3);
        addSpec(adidas, "Material", "Lino");

        JsonNode facets = facets("brand", "nike", "attr", "color:azul", "spec", "material:lino", "search", "nike");

        assertThat(options(facets.get("brands"))).containsExactly("Nike=0");
        assertThat(group(facets, "attributes", "color")).containsExactly("Azul=0");
        assertThat(group(facets, "specs", "material")).containsExactly("Lino=0");
        // Lo que no existe no se inventa.
        assertThat(facets("brand", "no-existe", "attr", "talla:xxl", "spec", "voltaje:220").get("specs")).isEmpty();
    }

    @Test
    @DisplayName("Las características van en el orden de la página «Filtros», y sus valores con los números como números")
    void specsFollowTheMerchantsOrderAndValuesTheNaturalOne() throws Exception {
        enableFilters(store, "Origen", "Largo");
        for (String largo : new String[]{"10 mm", "2 mm", "2,5 mm", "1.200 mm", "Ñandú", "Nube", "ala"}) {
            Product product = simple("Producto");
            addSpec(product, "Largo", largo);
            addSpec(product, "Origen", "Chile");
        }

        JsonNode facets = facets();

        assertThat(groupNames(facets.get("specs"))).containsExactly("Origen", "Largo");
        assertThat(group(facets, "specs", "largo")).containsExactly(
                "2 mm=1", "2,5 mm=1", "10 mm=1", "1.200 mm=1", "ala=1", "Nube=1", "Ñandú=1");
    }

    @Test
    @DisplayName("Dos formas de escribir un valor son una opción, con la más usada; uno de más de 100 caracteres no es opción")
    void spellingsAreOneOptionAndLongTextsAreNone() throws Exception {
        enableFilters(store, "Material", "Ingredientes");
        addSpec(simple("Uno"), "Material", "Algodón");
        addSpec(simple("Dos"), "material", "Algodón");
        addSpec(simple("Tres"), "MATERIAL", "algodon");
        addSpec(simple("Cuatro"), "Ingredientes", "x".repeat(101));
        addSpec(simple("Cinco"), "Ingredientes", "y".repeat(100));

        JsonNode facets = facets();

        assertThat(group(facets, "specs", "material")).containsExactly("Algodón=3");
        assertThat(group(facets, "specs", "ingredientes")).containsExactly("y".repeat(100) + "=1");
    }

    @Test
    @DisplayName("No cuenta productos inactivos, variantes inactivas ni lo de otra tienda")
    void hiddenProductsAndOtherStoresAreNotCounted() throws Exception {
        enableFilters(store, "Material");
        Product oculto = shirt("Oculto", "Nike");
        variant(oculto, "Rojo", "M", 3);
        oculto.setActive(false);
        addSpec(oculto, "Material", "Algodón");
        Product visible = shirt("Visible", null);
        variant(visible, "Azul", "S", 3).setActive(false);
        productRepository.flush();

        Store other = createStore("conteos-otra");
        enableFilters(other, "Voltaje");
        Product foreign = createVariableProduct(other, createCategory(other, "Cat"), "Ajena");
        foreign.setBrand(createBrand(other, "Nike"));
        createVariation(foreign, "AJENA", PRICE, 3, valueOf(createAttribute(other, "Talla", AttributeType.BUTTON, "M"), "M"));
        addSpec(foreign, "Voltaje", "220 V");

        JsonNode facets = facets();

        assertThat(facets.get("brands")).isEmpty();
        assertThat(facets.get("attributes")).isEmpty();
        assertThat(facets.get("specs")).isEmpty();
    }

    @Test
    @DisplayName("Con más de 100 marcas vienen las de más productos, y la marcada aunque tenga pocos")
    void optionsAreCapped() throws Exception {
        for (int i = 0; i < 102; i++) {
            simple("Uno").setBrand(createBrand(store, "Marca " + i));
        }
        Brand grande = createBrand(store, "Zeta");
        simple("Grande").setBrand(grande);
        simple("Grande").setBrand(grande);
        productRepository.flush();

        assertThat(options(facets().get("brands"))).hasSize(100).contains("Zeta=2").doesNotContain("Marca 101=1");
        assertThat(options(facets("brand", "marca-101").get("brands"))).hasSize(100).contains("Zeta=2", "Marca 101=1");
    }

    @Test
    @DisplayName("La cantidad de consultas no crece con los productos ni con las opciones")
    void theNumberOfQueriesDoesNotGrow() throws Exception {
        assertThat(queriesForAStoreWith(6)).isEqualTo(queriesForAStoreWith(2));
    }

    // --- ayudas ------------------------------------------------------------------------------------

    /** Marca cada opción además de lo ya elegido en los demás filtros, y compara su número con el total del listado. */
    private int compareWithListing(JsonNode options, String param, String prefix, String[] selection) throws Exception {
        List<String> others = new ArrayList<>();
        for (int i = 0; i < selection.length; i += 2) {
            boolean own = selection[i].equals(param) && selection[i + 1].startsWith(prefix);
            if (!own) {
                others.add(selection[i]);
                others.add(selection[i + 1]);
            }
        }
        int compared = 0;
        for (JsonNode option : options) {
            List<String> marked = new ArrayList<>(others);
            marked.add(param);
            marked.add(prefix + option.get("key").asText());
            JsonNode listing = request("/api/v1/products", marked.toArray(String[]::new));
            assertThat(option.get("count").asLong())
                    .as("%s%s con %s", prefix, option.get("name").asText(), others)
                    .isEqualTo(listing.get("totalElements").asLong());
            compared++;
        }
        return compared;
    }

    private long queriesForAStoreWith(int products) throws Exception {
        Store other = createStore("consultas-" + products);
        Category cat = createCategory(other, "Cat");
        enableFilters(other, "Material");
        String[] values = new String[products];
        for (int i = 0; i < products; i++) {
            values[i] = "T" + i;
        }
        Attribute size = createAttribute(other, "Talla", AttributeType.BUTTON, values);
        for (int i = 0; i < products; i++) {
            Product product = createVariableProduct(other, cat, "Producto");
            product.setBrand(createBrand(other, "Marca " + i));
            createVariation(product, "C-" + nextSeq(), PRICE, 3, valueOf(size, values[i]));
            addSpec(product, "Material", "Material " + i);
        }
        entityManager.flush();
        entityManager.clear();
        Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        long before = statistics.getPrepareStatementCount();
        mockMvc.perform(get("/api/v1/products/facets").param("brand", "marca-0").param("attr", "talla:t0")
                .param("spec", "material:material 0").header("Host", hostHeader(other)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.brands.length()").value(1))
                .andExpect(jsonPath("$.specs[0].options[0].count").value(1));
        return statistics.getPrepareStatementCount() - before;
    }

    private JsonNode facets(String... namesAndValues) throws Exception {
        return request("/api/v1/products/facets", namesAndValues);
    }

    private JsonNode request(String path, String... namesAndValues) throws Exception {
        var request = get(path).header("Host", hostHeader(store));
        for (int i = 0; i < namesAndValues.length; i += 2) {
            request.param(namesAndValues[i], namesAndValues[i + 1]);
        }
        MockHttpServletResponse response = mockMvc.perform(request).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        return objectMapper.readTree(body);
    }

    private static List<String> group(JsonNode facets, String type, String key) {
        for (JsonNode group : facets.get(type)) {
            if (group.get("key").asText().equals(key)) {
                return options(group.get("options"));
            }
        }
        return List.of();
    }

    private static List<String> groupNames(JsonNode groups) {
        List<String> names = new ArrayList<>();
        groups.forEach(group -> names.add(group.get("name").asText()));
        return names;
    }

    private static List<String> options(JsonNode options) {
        List<String> rows = new ArrayList<>();
        options.forEach(option -> rows.add(option.get("name").asText() + "=" + option.get("count").asLong()));
        return rows;
    }

    private void enableFilters(Store owner, String... names) {
        int order = 1;
        for (String name : names) {
            specFilterRepository.saveAndFlush(SpecFilter.builder().store(owner).name(name).nameKey(SpecKeys.nameKey(name))
                    .sortOrder(order++).build());
        }
    }

    private Product shirt(String name, String brand) {
        Product product = createVariableProduct(store, category, name);
        if (brand != null) {
            String slug = brand.toLowerCase();
            product.setBrand(brandRepository.findByStoreIdAndSlug(store.getId(), slug)
                    .orElseGet(() -> createBrand(store, brand)));
        }
        return product;
    }

    private Product simple(String name) {
        return createProduct(store, category, name, PRICE);
    }

    private ProductVariation variant(Product product, String colorValue, String size, int stock) {
        return createVariation(product, "SKU-" + nextSeq(), PRICE, stock, valueOf(color, colorValue), valueOf(talla, size));
    }
}
