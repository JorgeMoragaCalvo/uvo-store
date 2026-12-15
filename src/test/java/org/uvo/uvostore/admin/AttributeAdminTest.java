package org.uvo.uvostore.admin;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Etapa 1 por rubro. Los atributos desde el panel: antes un slug vacío o repetido y un tipo desconocido eran un 500, un
 * Color podía quedar sin color, y un valor en uso se borraba y desaparecía en silencio de sus variantes.
 */
class AttributeAdminTest extends IntegrationTestSupport {

    @PersistenceContext
    private EntityManager entityManager;

    private Store store;
    private String token;

    @BeforeEach
    void storeWithAdmin() throws Exception {
        store = createStore("atributos");
        token = loginAdmin(store, createAdmin(store, "atributos"));
    }

    @Test
    @DisplayName("Sin slug, se genera del nombre y sin tildes")
    void theSlugIsGeneratedWithoutAccents() throws Exception {
        create("{\"name\":\"Tamaño\",\"type\":\"button\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value("tamano"))
                .andExpect(jsonPath("$.type").value("button"));
    }

    @Test
    @DisplayName("Al editar sin slug se conserva el anterior")
    void editingWithoutASlugKeepsIt() throws Exception {
        Attribute talla = createAttribute(store, "Talla", AttributeType.BUTTON);

        mockMvc.perform(auth(put("/api/admin/attributes/" + talla.getId()))
                        .contentType("application/json").content("{\"name\":\"Talla de zapato\",\"type\":\"select\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Talla de zapato"))
                .andExpect(jsonPath("$.slug").value("talla"))
                .andExpect(jsonPath("$.type").value("select"));
    }

    @Test
    @DisplayName("Un nombre repetido, vacío o un tipo desconocido son un 400 con un mensaje claro")
    void invalidAttributesAreRejected() throws Exception {
        createAttribute(store, "Talla", AttributeType.BUTTON);

        create("{\"name\":\"talla\",\"type\":\"button\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Ya existe un atributo «Talla»."));
        create("{\"name\":\"  \",\"type\":\"button\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("nombre")));
        create("{\"name\":\"Material\",\"type\":\"radio\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("Tipo no válido")));
        create("{\"name\":\"Material\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("Tipo no válido")));
    }

    @Test
    @DisplayName("Un valor de un atributo Color exige su color, en formato #rrggbb")
    void aSwatchValueNeedsItsColor() throws Exception {
        Attribute color = createAttribute(store, "Color", AttributeType.SWATCH);

        createValue(color, "{\"value\":\"Rojo\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("Elige el color")));
        createValue(color, "{\"value\":\"Rojo\",\"colorHex\":\"red\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("#rrggbb")));
        createValue(color, "{\"value\":\"Rojo\",\"colorHex\":\"#D32F2F\",\"sortOrder\":1}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.values[0].value").value("Rojo"))
                .andExpect(jsonPath("$.values[0].slug").value("rojo"))
                .andExpect(jsonPath("$.values[0].colorHex").value("#d32f2f"));
        createValue(color, "{\"value\":\"rojo\",\"colorHex\":\"#ff0000\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("El atributo ya tiene el valor «Rojo»."));
    }

    @Test
    @DisplayName("Un valor en uso no se borra; uno sin uso se borra de verdad")
    void aValueInUseIsNotDeleted() throws Exception {
        Attribute talla = createAttribute(store, "Talla", AttributeType.BUTTON, "S", "M");
        Product product = createVariableProduct(store, createCategory(store, "Poleras"), "Polera");
        createVariation(product, "POL-" + nextSeq(), BigDecimal.valueOf(9990), 1, valueOf(talla, "M"));
        Long m = valueOf(talla, "M").getId();
        Long s = valueOf(talla, "S").getId();

        mockMvc.perform(auth(delete("/api/admin/attributes/values/" + m)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("lo usa 1 variante")));

        mockMvc.perform(auth(delete("/api/admin/attributes/values/" + s)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.values[*].value").value(not(hasItem("S"))));
        entityManager.flush();
        entityManager.clear();

        mockMvc.perform(auth(get("/api/admin/attributes")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].values[*].value").value(not(hasItem("S"))))
                .andExpect(jsonPath("$[0].values[*].value").value(hasItem("M")));
    }

    @Test
    @DisplayName("Un atributo o un valor de otra tienda es un 404")
    void anotherStoresAttributeIsNotFound() throws Exception {
        Store other = createStore("atributos-otra");
        Attribute foreign = createAttribute(other, "Color", AttributeType.SWATCH, "Verde=#388e3c");

        mockMvc.perform(auth(put("/api/admin/attributes/" + foreign.getId()))
                        .contentType("application/json").content("{\"name\":\"Mío\",\"type\":\"button\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(auth(delete("/api/admin/attributes/values/" + valueOf(foreign, "Verde").getId())))
                .andExpect(status().isNotFound());
        createValue(foreign, "{\"value\":\"Rojo\",\"colorHex\":\"#ff0000\"}").andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Con products.view se listan; crear exige products.manage")
    void viewersCanListButNotCreate() throws Exception {
        String viewer = loginAdmin(store, createAdminWithPermissions(store, "lector", "products.view"));

        mockMvc.perform(get("/api/admin/attributes")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + viewer))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/admin/attributes")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + viewer)
                        .contentType("application/json").content("{\"name\":\"Talla\",\"type\":\"button\"}"))
                .andExpect(status().isForbidden());
    }

    // --- fixtures ----------------------------------------------------------------------------------

    private ResultActions create(String body) throws Exception {
        return mockMvc.perform(auth(post("/api/admin/attributes")).contentType("application/json").content(body));
    }

    private ResultActions createValue(Attribute attribute, String body) throws Exception {
        return mockMvc.perform(auth(post("/api/admin/attributes/" + attribute.getId() + "/values"))
                .contentType("application/json").content(body));
    }

    private <T extends AbstractMockHttpServletRequestBuilder<?>> T auth(T request) {
        request.header("Host", hostHeader(store)).header("Authorization", "Bearer " + token);
        return request;
    }
}
