package org.uvo.uvostore.admin;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductImage;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.ProductVariationAttribute;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.ProductImageRepository;
import org.uvo.uvostore.repository.ProductVariationAttributeRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Etapa 1 por rubro. Las variantes desde el panel: antes el servicio aceptaba una variante sin valores, en un producto
 * simple, con la combinación de otra, con precio 0 o con el SKU de otro producto, y reasignar un valor reventaba con
 * {@code pva_var_attr_uniq}.
 */
class ProductVariationAdminTest extends IntegrationTestSupport {

    @Autowired
    private ProductImageRepository productImageRepository;
    @Autowired
    private ProductVariationAttributeRepository variationAttributeRepository;
    @PersistenceContext
    private EntityManager entityManager;

    private Store store;
    private String token;
    private Category category;
    private Product product;
    private Attribute color;
    private Attribute talla;

    @BeforeEach
    void storeWithAVariableProduct() throws Exception {
        store = createStore("variantes");
        token = loginAdmin(store, createAdmin(store, "variantes"));
        category = createCategory(store, "Poleras");
        product = createVariableProduct(store, category, "Polera");
        color = createAttribute(store, "Color", AttributeType.SWATCH, "Rojo=#d32f2f", "Azul=#1976d2");
        talla = createAttribute(store, "Talla", AttributeType.BUTTON, "S", "M", "L");
    }

    // --- crear ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("Sin SKU, se genera del padre y los valores, en el orden de los atributos")
    void theSkuIsGeneratedFromTheParentAndTheValues() throws Exception {
        add(body(values("Rojo", "M"), 9990, 5))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variations[0].sku").value(product.getSku() + "-ROJO-M"))
                .andExpect(jsonPath("$.price").value(9990))
                .andExpect(jsonPath("$.stock").value(5));
    }

    @Test
    @DisplayName("Si el SKU generado ya está ocupado, se le agrega -2")
    void aTakenGeneratedSkuGetsASuffix() throws Exception {
        Map<String, Object> azul = body(values("Azul", "M"), 9990, 1);
        azul.put("sku", product.getSku() + "-ROJO-M");
        add(azul).andExpect(status().isOk());

        add(body(values("Rojo", "M"), 9990, 1)).andExpect(status().isOk());

        assertThat(variationRepository.findByProductId(product.getId()))
                .extracting(ProductVariation::getSku)
                .contains(product.getSku() + "-ROJO-M-2");
    }

    @Test
    @DisplayName("Una variante sin valores, sin precio o con precio 0 no se crea")
    void aVariantNeedsValuesAndAPrice() throws Exception {
        add(body(Map.of(), 9990, 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("al menos un valor")));
        Map<String, Object> withoutPrice = body(values("Rojo", "M"), 0, 1);
        withoutPrice.remove("price");
        add(withoutPrice)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("Indica el precio")));
        add(body(values("Rojo", "M"), 0, 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("mayor que 0")));

        assertThat(variationRepository.findByProductId(product.getId())).isEmpty();
    }

    @Test
    @DisplayName("El stock y el peso no pueden ser negativos, y el precio normal debe ser mayor que el precio")
    void amountsAreChecked() throws Exception {
        add(body(values("Rojo", "M"), 9990, -1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("stock")));
        Map<String, Object> heavy = body(values("Rojo", "M"), 9990, 1);
        heavy.put("weight", -0.5);
        add(heavy)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("peso")));
        Map<String, Object> notASale = body(values("Rojo", "M"), 9990, 1);
        notASale.put("compareAtPrice", 9990);
        add(notASale)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("precio normal")));
    }

    @Test
    @DisplayName("Un producto simple no admite variantes")
    void aSimpleProductHasNoVariants() throws Exception {
        Product simple = createProduct(store, category, "Taza", BigDecimal.valueOf(4990));

        mockMvc.perform(auth(post("/api/admin/products/" + simple.getId() + "/variations"))
                        .contentType("application/json").content(json(body(values("Rojo", "M"), 9990, 1))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("no tiene variantes")));
    }

    @Test
    @DisplayName("Cada valor debe ser de su atributo y de la tienda")
    void valuesMustBelongToTheirAttributeAndTheStore() throws Exception {
        Map<Long, Long> mixedUp = new HashMap<>();
        mixedUp.put(color.getId(), valueOf(talla, "M").getId());
        add(body(mixedUp, 9990, 1)).andExpect(status().isBadRequest());

        Store other = createStore("variantes-otra");
        Attribute foreign = createAttribute(other, "Color", AttributeType.SWATCH, "Verde=#388e3c");
        add(body(Map.of(foreign.getId(), valueOf(foreign, "Verde").getId()), 9990, 1))
                .andExpect(status().isBadRequest());

        assertThat(variationRepository.findByProductId(product.getId())).isEmpty();
    }

    @Test
    @DisplayName("Todas las variantes usan los mismos atributos, y una combinación no se repite aunque esté desactivada")
    void attributesMatchAndCombinationsAreUnique() throws Exception {
        add(body(values("Rojo", "M"), 9990, 1)).andExpect(status().isOk());

        add(body(Map.of(color.getId(), valueOf(color, "Azul").getId()), 9990, 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("mismos atributos")));

        ProductVariation rojoM = only();
        Map<String, Object> off = new HashMap<>();
        off.put("active", false);
        update(rojoM.getId(), off).andExpect(status().isOk());
        add(body(values("Rojo", "M"), 9990, 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("Color: Rojo, Talla: M")))
                .andExpect(jsonPath("$.message").value(containsString("desactivada")));
    }

    // --- SKU -----------------------------------------------------------------------------------------

    @Test
    @DisplayName("Un SKU no se repite ni entre variantes ni entre una variante y un producto")
    void aSkuIsUniqueAcrossProductsAndVariants() throws Exception {
        String sku = "POL-" + nextSeq();
        Map<String, Object> first = body(values("Rojo", "M"), 9990, 1);
        first.put("sku", sku);
        add(first).andExpect(status().isOk());

        Map<String, Object> second = body(values("Azul", "M"), 9990, 1);
        second.put("sku", sku);
        add(second)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("lo usa la variante «" + product.getName()
                        + " (Color: Rojo, Talla: M)»")));

        Product simple = createProduct(store, category, "Taza", BigDecimal.valueOf(4990));
        Map<String, Object> third = body(values("Azul", "S"), 9990, 1);
        third.put("sku", simple.getSku());
        add(third)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("ya lo usa el producto")));

        // Y al revés: un producto simple tampoco toma el SKU de una variante.
        mockMvc.perform(auth(multipart("/api/admin/products"))
                        .param("productType", "simple").param("name", "Gorro").param("categoryId",
                                String.valueOf(category.getId()))
                        .param("active", "true").param("isFeatured", "false").param("isNew", "false")
                        .param("sortOrder", "0").param("isOnSale", "false").param("sku", sku).param("price", "5990")
                        .param("stock", "3").param("manageStock", "true"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("lo usa la variante")));
    }

    // --- editar --------------------------------------------------------------------------------------

    @Test
    @DisplayName("Reasignar un valor actualiza el vínculo en su lugar (antes chocaba con pva_var_attr_uniq)")
    void reassigningAValueUpdatesTheLink() throws Exception {
        add(body(values("Rojo", "M"), 9990, 1)).andExpect(status().isOk());
        ProductVariation variation = only();

        Map<String, Object> change = new HashMap<>();
        change.put("attributeValueIdsByAttributeId", values("Azul", "L"));
        update(variation.getId(), change).andExpect(status().isOk());
        entityManager.flush();
        entityManager.clear();

        List<ProductVariationAttribute> links = variationAttributeRepository.findByVariationId(variation.getId());
        assertThat(links).hasSize(2);
        assertThat(links).extracting(link -> link.getAttributeValue().getValue()).containsExactlyInAnyOrder("Azul", "L");
    }

    @Test
    @DisplayName("Al editar, un SKU, precio o stock nulos se conservan; la oferta, el peso y la foto se reemplazan")
    void nullsOnUpdate() throws Exception {
        Map<String, Object> created = body(values("Rojo", "M"), 9990, 5);
        created.put("compareAtPrice", 12990);
        created.put("weight", 0.3);
        add(created).andExpect(status().isOk());
        ProductVariation variation = only();
        String sku = variation.getSku();

        update(variation.getId(), new HashMap<>()).andExpect(status().isOk());
        entityManager.flush();
        entityManager.clear();

        ProductVariation stored = variationRepository.findById(variation.getId()).orElseThrow();
        assertThat(stored.getSku()).isEqualTo(sku);
        assertThat(stored.getPrice()).isEqualByComparingTo("9990");
        assertThat(stored.getStock()).isEqualTo(5);
        assertThat(stored.getCompareAtPrice()).isNull();
        assertThat(stored.getWeight()).isNull();
        assertThat(stored.isActive()).isTrue();
    }

    @Test
    @DisplayName("Desactivar una variante saca su precio y su stock del padre")
    void deactivatingAVariantUpdatesTheParent() throws Exception {
        add(body(values("Rojo", "M"), 9990, 5)).andExpect(status().isOk());
        add(body(values("Azul", "M"), 12990, 3)).andExpect(status().isOk());
        ProductVariation rojo = byValue("Rojo");
        assertThat(productRepository.findById(product.getId()).orElseThrow().getStock()).isEqualTo(8);

        Map<String, Object> off = new HashMap<>();
        off.put("active", false);
        update(rojo.getId(), off)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(12990))
                .andExpect(jsonPath("$.stock").value(3));
    }

    @Test
    @DisplayName("Una variante con el id de otro producto en la ruta es un 404")
    void anotherProductInTheRouteIsNotFound() throws Exception {
        add(body(values("Rojo", "M"), 9990, 5)).andExpect(status().isOk());
        ProductVariation variation = only();
        Product other = createVariableProduct(store, category, "Otra");

        mockMvc.perform(auth(put("/api/admin/products/" + other.getId() + "/variations/" + variation.getId()))
                        .contentType("application/json").content("{\"price\":1}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(auth(delete("/api/admin/products/" + other.getId() + "/variations/" + variation.getId())))
                .andExpect(status().isNotFound());

        assertThat(variationRepository.findById(variation.getId()).orElseThrow().getPrice()).isEqualByComparingTo("9990");
    }

    @Test
    @DisplayName("Una variante sin ventas se borra y el padre vuelve a 0")
    void aVariantWithoutSalesIsDeleted() throws Exception {
        add(body(values("Rojo", "M"), 9990, 5)).andExpect(status().isOk());
        ProductVariation variation = only();

        mockMvc.perform(auth(delete("/api/admin/products/" + product.getId() + "/variations/" + variation.getId())))
                .andExpect(status().isNoContent());
        entityManager.flush();
        entityManager.clear();

        assertThat(variationRepository.findById(variation.getId())).isEmpty();
        Product parent = productRepository.findById(product.getId()).orElseThrow();
        assertThat(parent.getStock()).isZero();
        assertThat(parent.getPrice()).isEqualByComparingTo("0");
    }

    // --- lo que ve la tienda ---------------------------------------------------------------------------

    @Test
    @DisplayName("variantOptions va ordenado (atributos por nombre, valores por orden) y sin las variantes inactivas")
    void variantOptionsAreOrderedAndSkipInactiveVariants() throws Exception {
        createVariation(product, "V-" + nextSeq(), BigDecimal.valueOf(9990), 1, valueOf(talla, "L"), valueOf(color, "Azul"));
        createVariation(product, "V-" + nextSeq(), BigDecimal.valueOf(9990), 1, valueOf(color, "Rojo"), valueOf(talla, "S"));
        ProductVariation inactive = createVariation(product, "V-" + nextSeq(), BigDecimal.valueOf(9990), 1,
                valueOf(color, "Rojo"), valueOf(talla, "M"));
        inactive.setActive(false);
        entityManager.flush();
        entityManager.clear();

        String response = mockMvc.perform(get("/api/v1/products/" + product.getSlug()).header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode options = objectMapper.readTree(response).path("variantOptions");

        assertThat(options).hasSize(2);
        assertThat(options.get(0).path("name").asText()).isEqualTo("Color");
        assertThat(options.get(0).path("type").asText()).isEqualTo("swatch");
        assertThat(options.get(0).path("values").findValuesAsText("value")).containsExactly("Rojo", "Azul");
        assertThat(options.get(0).path("values").get(0).path("colorHex").asText()).isEqualTo("#d32f2f");
        assertThat(options.get(1).path("name").asText()).isEqualTo("Talla");
        assertThat(options.get(1).path("values").findValuesAsText("value"))
                .as("M solo la usa una variante inactiva").containsExactly("S", "L");
    }

    @Test
    @DisplayName("Un producto simple trae variantOptions vacío")
    void aSimpleProductHasNoOptions() throws Exception {
        Product simple = createProduct(store, category, "Taza", BigDecimal.valueOf(4990));

        mockMvc.perform(get("/api/v1/products/" + simple.getSlug()).header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variantOptions").isEmpty());
    }

    // --- fotos ---------------------------------------------------------------------------------------

    @Test
    @DisplayName("La foto de la variante es una de la galería del producto, y quitarla de la galería la deja sin foto")
    void theVariantPhotoComesFromTheGallery() throws Exception {
        ProductImage photo = photo(product);
        Map<String, Object> created = body(values("Rojo", "M"), 9990, 1);
        created.put("imageId", photo.getId());
        String response = add(created).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode json = objectMapper.readTree(response);
        assertThat(json.path("variations").get(0).path("image").asText())
                .as("la misma URL que la foto de la galería")
                .isEqualTo(json.path("images").get(0).path("url").asText());

        Product other = createVariableProduct(store, category, "Otra");
        Map<String, Object> foreign = body(values("Azul", "M"), 9990, 1);
        foreign.put("imageId", photo(other).getId());
        add(foreign)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("no es de este producto")));

        mockMvc.perform(auth(delete("/api/admin/products/" + product.getId() + "/images/" + photo.getId())))
                .andExpect(status().is2xxSuccessful());
        entityManager.flush();
        entityManager.clear();

        assertThat(only().getImage()).isNull();
    }

    // --- fixtures ----------------------------------------------------------------------------------

    private Map<Long, Long> values(String colorValue, String tallaValue) {
        Map<Long, Long> values = new LinkedHashMap<>();
        values.put(color.getId(), valueOf(color, colorValue).getId());
        values.put(talla.getId(), valueOf(talla, tallaValue).getId());
        return values;
    }

    private static Map<String, Object> body(Map<Long, Long> values, long price, int stock) {
        Map<String, Object> body = new HashMap<>();
        body.put("attributeValueIdsByAttributeId", values);
        body.put("price", price);
        body.put("stock", stock);
        return body;
    }

    private ResultActions add(Map<String, Object> body) throws Exception {
        return mockMvc.perform(auth(post("/api/admin/products/" + product.getId() + "/variations"))
                .contentType("application/json").content(json(body)));
    }

    private ResultActions update(Long variationId, Map<String, Object> body) throws Exception {
        return mockMvc.perform(auth(put("/api/admin/products/" + product.getId() + "/variations/" + variationId))
                .contentType("application/json").content(json(body)));
    }

    private ProductVariation only() {
        List<ProductVariation> variations = variationRepository.findByProductId(product.getId());
        assertThat(variations).hasSize(1);
        return variations.getFirst();
    }

    private ProductVariation byValue(String value) {
        return variationRepository.findByProductId(product.getId()).stream()
                .filter(v -> v.getAttributeAssignments().stream()
                        .map(ProductVariationAttribute::getAttributeValue)
                        .map(AttributeValue::getValue)
                        .anyMatch(value::equals))
                .findFirst().orElseThrow();
    }

    private ProductImage photo(Product owner) {
        ProductImage image = new ProductImage();
        image.setStore(store);
        image.setProduct(owner);
        image.setImagePath("products/variante-" + nextSeq() + ".png");
        image = productImageRepository.save(image);
        owner.getProductImages().add(image);
        return image;
    }

    private String json(Object body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    private <T extends AbstractMockHttpServletRequestBuilder<?>> T auth(T request) {
        request.header("Host", hostHeader(store)).header("Authorization", "Bearer " + token);
        return request;
    }
}
