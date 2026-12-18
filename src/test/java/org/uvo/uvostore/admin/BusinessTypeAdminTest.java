package org.uvo.uvostore.admin;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.entity.catalog.SpecFilter;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.tenant.enums.BusinessType;
import org.uvo.uvostore.repository.SpecFilterRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Etapa 4 por rubro. La tarjeta «Rubro» de Config. de tienda: elegir el rubro y agregar lo que sugiere su plantilla. */
class BusinessTypeAdminTest extends IntegrationTestSupport {

    @PersistenceContext
    private EntityManager entityManager;
    @Autowired
    private SpecFilterRepository specFilterRepository;

    private Store store;
    private String token;

    @BeforeEach
    void storeWithAdmin() throws Exception {
        store = createStore("rubro");
        token = loginAdmin(store, createAdmin(store, "rubro"));
    }

    @Test
    @DisplayName("Una tienda sin rubro es «Otro», que no sugiere nada")
    void aStoreStartsAsOther() throws Exception {
        perform(get("/api/admin/business-type")).andExpect(status().isOk())
                .andExpect(jsonPath("$.businessType").value("OTHER"))
                .andExpect(jsonPath("$.attributes").value(empty()))
                .andExpect(jsonPath("$.filters").value(empty()))
                .andExpect(jsonPath("$.benefits").value(empty()));
        perform(get("/api/admin/products/spec-suggestions")).andExpect(status().isOk())
                .andExpect(jsonPath("$").value(empty()));
    }

    @Test
    @DisplayName("Elegir el rubro dice lo que falta y no crea nada")
    void choosingATypeOnlySuggests() throws Exception {
        choose("APPAREL").andExpect(status().isOk())
                .andExpect(jsonPath("$.businessType").value("APPAREL"))
                .andExpect(jsonPath("$.attributes[*].name").value(contains("Talla", "Color")))
                .andExpect(jsonPath("$.attributes[*].existing").value(contains(false, false)))
                .andExpect(jsonPath("$.attributes[0].values[*].value").value(contains("XS", "S", "M", "L", "XL", "XXL")))
                .andExpect(jsonPath("$.attributes[1].values[0].colorHex").value("#000000"))
                .andExpect(jsonPath("$.filters").value(contains("Material")))
                .andExpect(jsonPath("$.benefits", hasSize(4)))
                .andExpect(jsonPath("$.benefits[0].icon").value("truck"));
        reload();

        assertThat(attributes()).isEmpty();
        assertThat(filterNames()).isEmpty();
        perform(get("/api/admin/business-type")).andExpect(jsonPath("$.businessType").value("APPAREL"));
        perform(get("/api/admin/products/spec-suggestions"))
                .andExpect(jsonPath("$").value(contains("Material", "Cuidados", "Origen")));
    }

    @Test
    @DisplayName("Agregar lo sugerido crea atributos y filtros; repetirlo no hace nada")
    void addingTheSuggestionsIsIdempotent() throws Exception {
        choose("APPAREL");
        addSuggestions().andExpect(status().isOk())
                .andExpect(jsonPath("$.attributes").value(empty()))
                .andExpect(jsonPath("$.filters").value(empty()))
                // Los beneficios siguen ahí: no se agregan solos.
                .andExpect(jsonPath("$.benefits", hasSize(4)));
        reload();

        Attribute size = attribute("talla");
        assertThat(size.getType()).isEqualTo(AttributeType.BUTTON);
        assertThat(valuesOf(size)).containsExactly("XS", "S", "M", "L", "XL", "XXL");
        assertThat(size.getValues()).extracting(AttributeValue::getSortOrder).containsExactly(1, 2, 3, 4, 5, 6);
        Attribute color = attribute("color");
        assertThat(color.getType()).isEqualTo(AttributeType.SWATCH);
        assertThat(color.getValues()).hasSize(13).allSatisfy(value -> assertThat(value.getColorHex()).isNotNull());
        assertThat(filterNames()).containsExactly("Material");

        addSuggestions().andExpect(status().isOk());
        reload();
        assertThat(attributes()).hasSize(2);
        assertThat(attribute("talla").getValues()).hasSize(6);
        assertThat(filterNames()).containsExactly("Material");
    }

    @Test
    @DisplayName("A los valores que ya están se les intercalan los que faltan, y lo propio de la tienda no se toca")
    void missingValuesGoInTheirPlace() throws Exception {
        Attribute size = createAttribute("Talla", AttributeType.SELECT, "S", "M", "L", "Única");
        choose("APPAREL")
                .andExpect(jsonPath("$.attributes[0].existing").value(true))
                .andExpect(jsonPath("$.attributes[0].values[*].value").value(contains("XS", "XL", "XXL")));
        addSuggestions();
        reload();

        Attribute saved = attribute("talla");
        assertThat(saved.getId()).isEqualTo(size.getId());
        assertThat(saved.getType()).as("conserva cómo se elige").isEqualTo(AttributeType.SELECT);
        assertThat(valuesOf(saved)).containsExactly("XS", "S", "M", "L", "XL", "XXL", "Única");
    }

    @Test
    @DisplayName("Si la tienda ordenó sus valores de otra forma, los que faltan van al final")
    void aCustomOrderIsRespected() throws Exception {
        createAttribute("Talla", AttributeType.BUTTON, "L", "M", "S");
        choose("APPAREL");
        addSuggestions();
        reload();

        assertThat(valuesOf(attribute("talla"))).containsExactly("L", "M", "S", "XS", "XL", "XXL");
    }

    @Test
    @DisplayName("Un atributo o un valor renombrado sigue siendo el mismo: no se duplica")
    void renamedOnesAreRecognized() throws Exception {
        Attribute size = createAttribute("Talla", AttributeType.BUTTON, "S", "M");
        // Renombrar no cambia el slug (AttributeServiceImpl).
        size.setName("Tamaño");
        size.getValues().get(1).setValue("Mediana");
        attributeRepository.save(size);

        choose("APPAREL")
                .andExpect(jsonPath("$.attributes[*].name").value(contains("Tamaño", "Color")))
                .andExpect(jsonPath("$.attributes[0].values[*].value").value(contains("XS", "L", "XL", "XXL")));
        addSuggestions();
        reload();

        assertThat(attributes()).hasSize(2);
        assertThat(valuesOf(attribute("talla"))).containsExactly("XS", "S", "Mediana", "L", "XL", "XXL");
    }

    @Test
    @DisplayName("A un atributo de tipo Color no se le agregan valores sin color")
    void aSwatchTakesNoColorlessValues() throws Exception {
        createAttribute("Número", AttributeType.SWATCH);
        choose("FOOTWEAR").andExpect(jsonPath("$.attributes[*].name").value(contains("Color")));
        addSuggestions();
        reload();

        assertThat(attribute("numero").getValues()).isEmpty();
    }

    @Test
    @DisplayName("Los filtros se suman al final, sin pasar del máximo ni repetir uno encendido")
    void filtersAreAppendedWithinTheLimit() throws Exception {
        for (int i = 1; i <= 9; i++) {
            enableFilter("Propio " + i, i);
        }
        // Material y Voltaje: solo cabe uno.
        choose("HARDWARE").andExpect(jsonPath("$.filters").value(contains("Material")));
        addSuggestions().andExpect(jsonPath("$.filters").value(empty()));
        reload();
        assertThat(filterNames()).hasSize(10).endsWith("Propio 9", "Material");
    }

    @Test
    @DisplayName("Una tienda de ropa y zapatos cambia de rubro y suma lo del otro: Talla y Número quedan aparte")
    void aSecondTypeAddsUp() throws Exception {
        choose("APPAREL");
        addSuggestions();
        choose("FOOTWEAR").andExpect(jsonPath("$.attributes[*].name").value(contains("Número")))
                .andExpect(jsonPath("$.filters").value(empty()));
        addSuggestions();
        reload();

        assertThat(valuesOf(attribute("talla"))).hasSize(6);
        assertThat(valuesOf(attribute("numero"))).hasSize(11).startsWith("35").endsWith("45");
        assertThat(attribute("color").getValues()).hasSize(13);
    }

    @Test
    @DisplayName("Una chocolatería elige «Alimentos» (V46): Tamaño y Sabor como botones y sin valores, sin filtros")
    void aFoodStoreGetsSizeAndFlavor() throws Exception {
        choose("FOOD").andExpect(status().isOk())
                .andExpect(jsonPath("$.attributes[*].name").value(contains("Tamaño", "Sabor")))
                .andExpect(jsonPath("$.filters").value(empty()))
                .andExpect(jsonPath("$.benefits[*].icon").value(contains("truck", "store", "gift", "shield-check")));
        addSuggestions().andExpect(status().isOk());
        // Al escribir, el CHECK de la base tiene que admitir FOOD.
        reload();

        assertThat(storeRepository.findById(store.getId()).orElseThrow().getBusinessType()).isEqualTo(BusinessType.FOOD);
        assertThat(attributes()).extracting(Attribute::getType).containsOnly(AttributeType.BUTTON);
        assertThat(attribute("tamano").getValues()).isEmpty();
        assertThat(attribute("sabor").getValues()).isEmpty();
        assertThat(filterNames()).isEmpty();
        perform(get("/api/admin/products/spec-suggestions")).andExpect(jsonPath("$").value(contains("Ingredientes",
                "Alérgenos", "Peso neto", "Conservación", "Duración", "Información nutricional")));
    }

    @Test
    @DisplayName("Cada llamada pide su permiso, y agregar pide el del catálogo")
    void everyCallNeedsItsPermission() throws Exception {
        choose("APPAREL");

        token = loginAdmin(store, createAdminWithPermissions(store, "lee-ajustes", "settings.view"));
        perform(get("/api/admin/business-type")).andExpect(status().isOk());
        choose("HARDWARE").andExpect(status().isForbidden());
        addSuggestions().andExpect(status().isForbidden());
        perform(get("/api/admin/products/spec-suggestions")).andExpect(status().isForbidden());

        token = loginAdmin(store, createAdminWithPermissions(store, "catalogo", "products.view", "products.manage"));
        perform(get("/api/admin/business-type")).andExpect(status().isForbidden());
        perform(get("/api/admin/products/spec-suggestions")).andExpect(status().isOk());
        addSuggestions().andExpect(status().isOk());
    }

    @Test
    @DisplayName("Un rubro vacío o desconocido es un 400 y no cambia el que había")
    void anInvalidTypeIsRejected() throws Exception {
        choose("APPAREL");
        choose("PANADERIA").andExpect(status().isBadRequest());
        perform(put("/api/admin/business-type").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());

        perform(get("/api/admin/business-type")).andExpect(jsonPath("$.businessType").value("APPAREL"));
    }

    @Test
    @DisplayName("El rubro y lo sugerido son de una sola tienda")
    void otherStoresAreUntouched() throws Exception {
        Store other = createStore("rubro-otra");
        choose("APPAREL");
        addSuggestions();
        reload();

        assertThat(storeRepository.findById(other.getId()).orElseThrow().getBusinessType()).isEqualTo(BusinessType.OTHER);
        assertThat(attributeRepository.findByStoreIdOrderByNameAsc(other.getId())).isEmpty();
        assertThat(specFilterRepository.findByStoreIdOrderBySortOrderAsc(other.getId())).isEmpty();
    }

    // --- apoyo -----------------------------------------------------------------------------------------

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.header("Host", hostHeader(store)).header("Authorization", "Bearer " + token));
    }

    private ResultActions choose(String type) throws Exception {
        return perform(put("/api/admin/business-type").contentType("application/json")
                .content("{\"businessType\":\"" + type + "\"}"));
    }

    private ResultActions addSuggestions() throws Exception {
        return perform(post("/api/admin/business-type/suggestions"));
    }

    private void reload() {
        entityManager.flush();
        entityManager.clear();
    }

    private Attribute createAttribute(String name, AttributeType type, String... values) {
        Attribute attribute = Attribute.builder().store(store).name(name).slug(slug(name)).type(type).build();
        int order = 0;
        for (String value : values) {
            attribute.getValues().add(AttributeValue.builder().store(store).attribute(attribute).value(value)
                    .slug(slug(value)).sortOrder(++order).build());
        }
        return attributeRepository.saveAndFlush(attribute);
    }

    private static String slug(String text) {
        return text.toLowerCase().replace("ú", "u");
    }

    private void enableFilter(String name, int order) {
        specFilterRepository.save(SpecFilter.builder().store(store).name(name)
                .nameKey(name.toLowerCase().replace(' ', '-')).sortOrder(order).build());
    }

    private List<Attribute> attributes() {
        return attributeRepository.findByStoreIdOrderByNameAsc(store.getId());
    }

    private Attribute attribute(String slug) {
        return attributeRepository.findByStoreIdAndSlug(store.getId(), slug).orElseThrow();
    }

    private static List<String> valuesOf(Attribute attribute) {
        return attribute.getValues().stream().map(AttributeValue::getValue).toList();
    }

    private List<String> filterNames() {
        return specFilterRepository.findByStoreIdOrderBySortOrderAsc(store.getId()).stream()
                .map(SpecFilter::getName).toList();
    }
}
