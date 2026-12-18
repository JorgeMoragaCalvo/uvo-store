package org.uvo.uvostore.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Etapa 5 por rubro. La guía de tallas de una categoría: una imagen con un texto opcional, que heredan las subcategorías
 * que no tienen una propia.
 */
class CategorySizeGuideTest extends IntegrationTestSupport {

    // La misma ruta que app.upload-dir: lo que se sube aquí son archivos de verdad (ver AdminProductImageTest).
    @Value("${app.upload-dir}")
    private String uploadDir;

    private final List<Path> writtenFiles = new ArrayList<>();

    @AfterEach
    void deleteUploadedFiles() throws IOException {
        for (Path file : writtenFiles) {
            Files.deleteIfExists(file);
        }
        writtenFiles.clear();
    }

    @Test
    @DisplayName("Se sube con sus indicaciones, y la ficha la muestra")
    void theGuideIsSavedAndShownOnTheProductPage() throws Exception {
        Fixture f = fixture("guide-save");
        Product product = createProduct(f.store, f.category, "Polera", BigDecimal.TEN);

        JsonNode saved = saved(update(f, f.category, guideImage(), "  Mide tu contorno.\r\nEntre dos tallas, elige la mayor.  "));

        assertThat(saved.get("sizeGuideImage").asText()).contains("/uploads/size-guides/");
        assertThat(fileFor(saved)).exists();
        // Los saltos de línea llegan como CRLF en un multipart.
        assertThat(saved.get("sizeGuideText").asText()).isEqualTo("Mide tu contorno.\nEntre dos tallas, elige la mayor.");
        // La guía no es la imagen de la categoría.
        assertThat(saved.get("image").isNull()).isTrue();

        productPage(f.store, product)
                .andExpect(jsonPath("$.sizeGuide.image").value(saved.get("sizeGuideImage").asText()))
                .andExpect(jsonPath("$.sizeGuide.text").value(saved.get("sizeGuideText").asText()));
    }

    @Test
    @DisplayName("Guardar sin tocar la guía la conserva; el texto vacío se borra, y otra imagen la reemplaza")
    void savingWithoutTheGuideKeepsIt() throws Exception {
        Fixture f = fixture("guide-keep");
        JsonNode first = saved(update(f, f.category, guideImage(), "Elige la mayor."));

        // Ni el archivo ni el texto: como guardaría un panel abierto desde antes de esta versión.
        JsonNode untouched = saved(update(f, f.category, null, null));
        assertThat(untouched.get("sizeGuideImage")).isEqualTo(first.get("sizeGuideImage"));
        assertThat(untouched.get("sizeGuideText").asText()).isEqualTo("Elige la mayor.");

        JsonNode withoutText = saved(update(f, f.category, null, " "));
        assertThat(withoutText.get("sizeGuideImage")).isEqualTo(first.get("sizeGuideImage"));
        assertThat(withoutText.get("sizeGuideText").isNull()).isTrue();

        JsonNode replaced = saved(update(f, f.category, guideImage(), "Otra."));
        assertThat(replaced.get("sizeGuideImage")).isNotEqualTo(first.get("sizeGuideImage"));
        assertThat(replaced.get("sizeGuideText").asText()).isEqualTo("Otra.");
    }

    @Test
    @DisplayName("Quitarla borra la imagen y el texto")
    void removingTheGuideClearsBoth() throws Exception {
        Fixture f = fixture("guide-remove");
        Product product = createProduct(f.store, f.category, "Polera", BigDecimal.TEN);
        saved(update(f, f.category, guideImage(), "Elige la mayor."));

        removeGuide(f, f.category, f.token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sizeGuideImage").isEmpty())
                .andExpect(jsonPath("$.sizeGuideText").isEmpty());

        productPage(f.store, product).andExpect(jsonPath("$.sizeGuide").isEmpty());
        // Repetirlo no falla.
        removeGuide(f, f.category, f.token).andExpect(status().isOk());
    }

    @Test
    @DisplayName("Un texto sin imagen, o demasiado largo, se rechaza y la categoría queda igual")
    void aTextWithoutAnImageIsRejected() throws Exception {
        Fixture f = fixture("guide-text");

        update(f, f.category, null, "Elige la mayor.")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Las indicaciones de la guía de tallas acompañan a una imagen: sube "
                        + "la imagen o deja las indicaciones vacías."));
        update(f, f.category, guideImage(), "x".repeat(1001))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Las indicaciones de la guía de tallas pueden tener hasta 1000 caracteres."));

        Category reloaded = categoryRepository.findById(f.category.getId()).orElseThrow();
        assertThat(reloaded.getName()).isEqualTo("Mujer");
        assertThat(reloaded.getSizeGuideImage()).isNull();
        assertThat(reloaded.getSizeGuideText()).isNull();
    }

    @Test
    @DisplayName("Una subcategoría usa la guía de la categoría padre más cercana que tenga, y la propia manda")
    void subcategoriesInheritTheClosestGuide() throws Exception {
        Fixture f = fixture("guide-inherit");
        Category child = child(f.store, "Poleras", f.category);
        Category grandchild = child(f.store, "Manga larga", child);
        Product product = createProduct(f.store, grandchild, "Polera manga larga", BigDecimal.TEN);

        productPage(f.store, product).andExpect(jsonPath("$.sizeGuide").isEmpty());

        // Dos niveles más arriba.
        JsonNode ofRoot = saved(update(f, f.category, guideImage(), "La de Mujer."));
        productPage(f.store, product)
                .andExpect(jsonPath("$.sizeGuide.image").value(ofRoot.get("sizeGuideImage").asText()))
                .andExpect(jsonPath("$.sizeGuide.text").value("La de Mujer."));

        // La más cercana gana, y va entera: sin texto propio, no se mezcla con el de la otra.
        JsonNode ofChild = saved(update(f, child, guideImage(), null));
        productPage(f.store, product)
                .andExpect(jsonPath("$.sizeGuide.image").value(ofChild.get("sizeGuideImage").asText()))
                .andExpect(jsonPath("$.sizeGuide.text").isEmpty());

        // El panel muestra solo la propia: la de Manga larga sigue vacía.
        mockMvc.perform(get("/api/admin/categories/" + grandchild.getId())
                        .header("Host", hostHeader(f.store)).header("Authorization", "Bearer " + f.token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sizeGuideImage").isEmpty());

        // Desactivar la categoría la saca del menú, pero sus subcategorías se siguen vendiendo con esa guía.
        child.setActive(false);
        categoryRepository.save(child);
        productPage(f.store, product)
                .andExpect(jsonPath("$.sizeGuide.image").value(ofChild.get("sizeGuideImage").asText()));
    }

    @Test
    @DisplayName("Un producto sin categoría no tiene guía, y en los listados no viene")
    void listingsDoNotCarryTheGuide() throws Exception {
        Fixture f = fixture("guide-list");
        Product listed = createProduct(f.store, f.category, "Polera", BigDecimal.TEN);
        Product loose = createProduct(f.store, null, "Suelto", BigDecimal.TEN);
        saved(update(f, f.category, guideImage(), null));

        productPage(f.store, loose).andExpect(jsonPath("$.sizeGuide").isEmpty());
        mockMvc.perform(get("/api/v1/products").param("category", f.category.getSlug()).header("Host", hostHeader(f.store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(listed.getId()))
                .andExpect(jsonPath("$.content[0].sizeGuide").isEmpty());
    }

    @Test
    @DisplayName("Solo la cambia quien administra categorías, y solo en su tienda")
    void onlyCategoryManagersOfTheStoreCanChangeIt() throws Exception {
        Fixture f = fixture("guide-perm");
        JsonNode guide = saved(update(f, f.category, guideImage(), "Elige la mayor."));

        String viewer = loginAdmin(f.store, createAdminWithPermissions(f.store, "guide-viewer", "categories.view"));
        removeGuide(f, f.category, viewer).andExpect(status().isForbidden());

        Fixture other = fixture("guide-other");
        removeGuide(other, f.category, other.token).andExpect(status().isNotFound());

        assertThat(categoryRepository.findById(f.category.getId()).orElseThrow().getSizeGuideImage())
                .isEqualTo(keyOf(guide));
    }

    // --- helpers -------------------------------------------------------------------------------

    private record Fixture(Store store, Category category, String token) {
    }

    private Fixture fixture(String prefix) throws Exception {
        Store store = createStore(prefix);
        Category category = createCategory(store, "Mujer");
        // createCategory numera el nombre, y aquí se comprueba que un rechazo no lo cambió.
        category.setName("Mujer");
        category = categoryRepository.save(category);
        return new Fixture(store, category, loginAdmin(store, createAdmin(store, prefix)));
    }

    private Category child(Store store, String name, Category parent) {
        Category category = createCategory(store, name);
        category.setName(name);
        category.setParent(parent);
        return categoryRepository.save(category);
    }

    private static MockMultipartFile guideImage() {
        return new MockMultipartFile("sizeGuideImage", "tallas.png", "image/png", pngBytes());
    }

    /** El PUT multipart que manda el formulario. null en la imagen o en el texto: ese campo no viaja. */
    private ResultActions update(Fixture f, Category category, MockMultipartFile guide, String text) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/admin/categories/" + category.getId());
        request.with(req -> {
            req.setMethod("PUT");
            return req;
        });
        if (guide != null) {
            request.file(guide);
        }
        if (text != null) {
            request.param("sizeGuideText", text);
        }
        if (category.getParent() != null) {
            request.param("parentId", String.valueOf(category.getParent().getId()));
        }
        return mockMvc.perform(request
                .header("Host", hostHeader(f.store))
                .header("Authorization", "Bearer " + f.token)
                .param("name", category.getName())
                .param("active", "true")
                .param("sortOrder", "0")
                .param("isFeatured", "false"));
    }

    private JsonNode saved(ResultActions response) throws Exception {
        JsonNode category = objectMapper.readTree(response.andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        writtenFiles.add(fileFor(category));
        return category;
    }

    private ResultActions removeGuide(Fixture f, Category category, String token) throws Exception {
        return mockMvc.perform(delete("/api/admin/categories/" + category.getId() + "/size-guide")
                .header("Host", hostHeader(f.store))
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions productPage(Store store, Product product) throws Exception {
        return mockMvc.perform(get("/api/v1/products/" + product.getSlug()).header("Host", hostHeader(store)))
                .andExpect(status().isOk());
    }

    private static String keyOf(JsonNode category) {
        String url = category.get("sizeGuideImage").asText();
        return url.substring(url.indexOf("/uploads/") + "/uploads/".length());
    }

    private Path fileFor(JsonNode category) {
        return Path.of(uploadDir).resolve(keyOf(category));
    }
}
