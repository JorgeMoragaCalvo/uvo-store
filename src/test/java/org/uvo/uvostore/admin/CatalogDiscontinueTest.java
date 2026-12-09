package org.uvo.uvostore.admin;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.OrderItem;
import org.uvo.uvostore.entity.order.enums.FulfillmentStatus;
import org.uvo.uvostore.entity.order.enums.OrderStatus;
import org.uvo.uvostore.entity.order.enums.PaymentStatus;
import org.uvo.uvostore.entity.pos.ProductSyncMapping;
import org.uvo.uvostore.entity.pos.enums.SyncDirection;
import org.uvo.uvostore.entity.pos.enums.SyncStatus;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.ProductSyncMappingRepository;
import org.uvo.uvostore.repository.ProductVariationRepository;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * V40. «Eliminar» en el panel borra lo que nadie usa y descontinúa lo que tiene historial.
 *
 * <p>Antes un producto con una orden daba 500 al borrarlo (order_items lo referencia con ON DELETE RESTRICT), uno
 * vinculado al POS se borraba con su vínculo, y una categoría con productos no se podía borrar nunca, con un aviso en
 * inglés. Descontinuado = sigue en la base, inactivo, fuera de la tienda y de la lista del panel, y restaurable.
 */
class CatalogDiscontinueTest extends IntegrationTestSupport {

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private ProductSyncMappingRepository mappingRepository;
    @Autowired
    private ProductVariationRepository variationRepository;

    @PersistenceContext
    private EntityManager entityManager;

    // La misma ruta que app.upload-dir (target/test-uploads en surefire): el borrado real se lleva el archivo.
    @Value("${app.upload-dir}")
    private String uploadDir;

    private final List<Path> writtenFiles = new ArrayList<>();
    private Store store;
    private String token;

    @BeforeEach
    void storeWithAdmin() throws Exception {
        store = createStore("descont");
        token = loginAdmin(store, createAdmin(store, "descont"));
    }

    @AfterEach
    void deleteUploadedFiles() throws IOException {
        for (Path file : writtenFiles) {
            Files.deleteIfExists(file);
        }
        writtenFiles.clear();
    }

    @Test
    @DisplayName("Un producto que nadie usa se borra de verdad, con el archivo de su imagen")
    void productWithoutHistoryIsDeletedWithItsImage() throws Exception {
        Category category = createCategory(store, "Cat");
        String response = mockMvc.perform(productForm(multipart("/api/admin/products"), "Producto con foto", "FOTO-" + nextSeq(), category)
                        .file(new MockMultipartFile("featuredImage", "foto.png", "image/png", pngBytes())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long productId = objectMapper.readTree(response).get("id").asLong();
        String url = objectMapper.readTree(response).get("images").get(0).get("url").asText();
        Path file = Paths.get(uploadDir).resolve(url.substring(url.indexOf("/uploads/") + "/uploads/".length()));
        writtenFiles.add(file);
        assertThat(file).exists();
        flushAndClear();

        deleteProduct(productId).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("DELETED"));

        assertThat(productRepository.findById(productId)).isEmpty();
        // STORAGE-01: el archivo se borra con el commit (StorageTransactions). Esta transacción de prueba se revierte,
        // y con ella vuelve el producto, así que su imagen tiene que seguir ahí. El commit: StorageTransactionsTest.
        assertThat(file).exists();
    }

    @Test
    @DisplayName("Un producto con una orden se descontinúa: sale de la tienda y del panel, y conserva sus ventas")
    void productWithAnOrderIsDiscontinued() throws Exception {
        Category category = createCategory(store, "Cat");
        Product product = createProduct(store, category, "Vendido", BigDecimal.valueOf(1000));
        orderFor(product);
        flushAndClear();

        deleteProduct(product.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));

        Product stored = productRepository.findById(product.getId()).orElseThrow();
        assertThat(stored.isDiscontinued()).isTrue();
        assertThat(stored.isActive()).isFalse();

        // La tienda.
        mockMvc.perform(get("/api/v1/products/" + product.getSlug()).header("Host", hostHeader(store)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/products").header("Host", hostHeader(store)))
                .andExpect(jsonPath("$.content[*].id", not(hasItem(product.getId().intValue()))));

        // El panel: fuera de la lista de siempre, dentro del filtro de descontinuados.
        adminGet("/api/admin/products")
                .andExpect(jsonPath("$.content[*].id", not(hasItem(product.getId().intValue()))));
        adminGet("/api/admin/products?discontinued=true")
                .andExpect(jsonPath("$.content[*].id", hasItem(product.getId().intValue())));

        // Sus ventas siguen en el reporte.
        adminGet("/api/admin/reports/products?startDate=" + LocalDate.now().minusDays(1)
                + "&endDate=" + LocalDate.now().plusDays(1))
                .andExpect(jsonPath("$.content[*].sku", hasItem(product.getSku())));
    }

    @Test
    @DisplayName("Un producto descontinuado no se activa ni se edita; restaurado, vuelve al panel inactivo")
    void discontinuedProductIsRestoredInactive() throws Exception {
        Category category = createCategory(store, "Cat");
        Product product = createProduct(store, category, "Vendido", BigDecimal.valueOf(1000));
        orderFor(product);
        flushAndClear();
        deleteProduct(product.getId()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));

        mockMvc.perform(post("/api/admin/products/" + product.getId() + "/toggle-active")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Este producto está descontinuado: restáuralo para activarlo."));
        var update = productForm(multipart("/api/admin/products/" + product.getId()), "Otro nombre", product.getSku(), category);
        update.with(req -> {
            req.setMethod("PUT");
            return req;
        });
        mockMvc.perform(update)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Este producto está descontinuado: restáuralo para editarlo."));

        mockMvc.perform(post("/api/admin/products/" + product.getId() + "/restore")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        adminGet("/api/admin/products")
                .andExpect(jsonPath("$.content[*].id", hasItem(product.getId().intValue())));
        assertThat(productRepository.findById(product.getId()).orElseThrow().isDiscontinued()).isFalse();
    }

    @Test
    @DisplayName("Un producto vinculado al POS se descontinúa aunque no tenga ventas, y conserva su vínculo")
    void posLinkedProductIsDiscontinuedAndKeepsItsLink() throws Exception {
        Product product = createProduct(store, createCategory(store, "Cat"), "Del POS", BigDecimal.valueOf(1000));
        ProductSyncMapping mapping = new ProductSyncMapping();
        mapping.setProduct(product);
        mapping.setExternalId(nextSeq());
        mapping.setExternalSku(product.getSku());
        mapping.setCompanyId(nextSeq());
        mapping.setSyncStatus(SyncStatus.ACTIVE);
        mapping.setSyncDirection(SyncDirection.FROM_POS);
        mapping.setSyncPrice(true);
        mapping.setSyncStock(true);
        mapping.setSyncName(true);
        mapping.setSyncDescription(false);
        mappingRepository.save(mapping);
        flushAndClear();

        deleteProduct(product.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));

        assertThat(productRepository.findById(product.getId())).isPresent();
        assertThat(mappingRepository.existsByProductId(product.getId())).isTrue();
    }

    @Test
    @DisplayName("El SKU de un producto descontinuado es un 400 claro, y un nombre repetido toma un slug libre")
    void skuAndNameOfADiscontinuedProduct() throws Exception {
        Category category = createCategory(store, "Cat");
        Product sold = createProduct(store, category, "Vendido", BigDecimal.valueOf(1000));
        orderFor(sold);
        flushAndClear();
        deleteProduct(sold.getId()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));

        mockMvc.perform(productForm(multipart("/api/admin/products"), "Nuevo", sold.getSku(), category))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("El SKU " + sold.getSku() + " lo usa el producto descontinuado «"
                        + sold.getName() + "». Restáuralo desde el filtro «Descontinuados» o usa otro SKU."));

        // Antes, dos productos con el mismo nombre chocaban con UNIQUE(store_id, slug) como un 500.
        String first = mockMvc.perform(productForm(multipart("/api/admin/products"), "Crema facial", "CF-A-" + nextSeq(), category))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String second = mockMvc.perform(productForm(multipart("/api/admin/products"), "Crema facial", "CF-B-" + nextSeq(), category))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(first).get("slug").asText()).isEqualTo("crema-facial");
        assertThat(objectMapper.readTree(second).get("slug").asText()).isEqualTo("crema-facial-2");
    }

    @Test
    @DisplayName("Una variante con ventas no se borra: es un 400 claro, no un 500")
    void variationWithSalesIsNotDeleted() throws Exception {
        Product product = createProduct(store, createCategory(store, "Cat"), "Con variantes", BigDecimal.ZERO);
        product.setProductType(ProductType.VARIABLE);
        productRepository.save(product);
        ProductVariation variation = new ProductVariation();
        variation.setStore(store);
        variation.setProduct(product);
        variation.setSku("VAR-" + nextSeq());
        variation.setPrice(BigDecimal.valueOf(1200));
        variation.setStock(5);
        variation = variationRepository.save(variation);
        Order order = orderFor(product);
        order.getItems().get(0).setVariation(variation);
        orderRepository.save(order);
        flushAndClear();

        mockMvc.perform(delete("/api/admin/products/" + product.getId() + "/variations/" + variation.getId())
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Esta variante tiene ventas: desactívala en lugar de eliminarla."));

        assertThat(variationRepository.findById(variation.getId())).isPresent();
    }

    @Test
    @DisplayName("Una categoría vacía se borra; con un producto vigente no, y el aviso está en español")
    void categoryIsDeletedOnlyWhenNothingLiveIsInside() throws Exception {
        Category empty = createCategory(store, "Vacía");
        Category withProduct = createCategory(store, "Con producto");
        createProduct(store, withProduct, "Vigente", BigDecimal.TEN);
        flushAndClear();

        deleteCategory(empty.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("DELETED"));
        assertThat(categoryRepository.findById(empty.getId())).isEmpty();

        deleteCategory(withProduct.getId())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "La categoría tiene 1 producto vigente. Muévelos a otra categoría o elimínalos antes de eliminarla."));
        assertThat(categoryRepository.findById(withProduct.getId())).isPresent();
    }

    @Test
    @DisplayName("Una categoría con solo productos descontinuados se descontinúa y el reporte conserva su nombre")
    void categoryWithOnlyDiscontinuedProductsIsDiscontinued() throws Exception {
        Category category = createCategory(store, "Temporada");
        // El slug que le daría el panel ("temporada-<n>"); la fixture usa "cat-<n>".
        category.setSlug(category.getName().toLowerCase().replace(' ', '-'));
        category = categoryRepository.save(category);
        Product product = createProduct(store, category, "Vendido", BigDecimal.valueOf(1000));
        orderFor(product);
        flushAndClear();
        deleteProduct(product.getId()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));
        flushAndClear();

        deleteCategory(category.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));

        Category stored = categoryRepository.findById(category.getId()).orElseThrow();
        assertThat(stored.isDiscontinued()).isTrue();
        assertThat(stored.isActive()).isFalse();
        mockMvc.perform(get("/api/v1/categories").header("Host", hostHeader(store)))
                .andExpect(jsonPath("$[*].id", not(hasItem(category.getId().intValue()))));
        adminGet("/api/admin/categories")
                .andExpect(jsonPath("$[*].id", not(hasItem(category.getId().intValue()))));
        adminGet("/api/admin/categories?discontinued=true")
                .andExpect(jsonPath("$[*].id", hasItem(category.getId().intValue())));
        adminGet("/api/admin/reports/products/by-category?startDate=" + LocalDate.now().minusDays(1)
                + "&endDate=" + LocalDate.now().plusDays(1))
                .andExpect(jsonPath("$[*].name", hasItem(category.getName())));

        // No recibe productos nuevos, y su nombre sigue ocupado: se sugiere restaurarla.
        mockMvc.perform(productForm(multipart("/api/admin/products"), "Nuevo", "NUEVO-" + nextSeq(), stored))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("está descontinuada")));
        mockMvc.perform(multipart("/api/admin/categories")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token)
                        .param("name", category.getName()).param("active", "true")
                        .param("sortOrder", "0").param("isFeatured", "false"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Ya existe la categoría descontinuada «" + category.getName()
                        + "» con ese nombre. Restáurala desde «Ver descontinuadas» o usa otro nombre."));
    }

    @Test
    @DisplayName("Restaurar pide restaurar antes la categoría descontinuada que lo contiene")
    void restoringInsideADiscontinuedCategoryIsRefused() throws Exception {
        Category parent = createCategory(store, "Padre");
        Category child = createCategory(store, "Hija");
        child.setParent(parent);
        categoryRepository.save(child);
        Product product = createProduct(store, child, "Vendido", BigDecimal.valueOf(1000));
        orderFor(product);
        flushAndClear();
        deleteProduct(product.getId()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));
        flushAndClear();
        deleteCategory(child.getId()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));
        flushAndClear();
        // La padre solo tiene una hija descontinuada: también se descontinúa.
        deleteCategory(parent.getId()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));
        flushAndClear();

        restore("/api/admin/products/" + product.getId())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("La categoría «" + child.getName()
                        + "» está descontinuada: restáurala antes de restaurar este producto."));
        restore("/api/admin/categories/" + child.getId())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("La categoría «" + parent.getName()
                        + "» está descontinuada: restáurala antes de restaurar esta."));

        restore("/api/admin/categories/" + parent.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
        flushAndClear();
        restore("/api/admin/categories/" + child.getId()).andExpect(status().isOk());
        flushAndClear();
        restore("/api/admin/products/" + product.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
    }

    // --- Apoyo -------------------------------------------------------------------------------------------------

    /**
     * Las fixtures se crean en la misma sesión que usan las peticiones: sin vaciarla, una categoría recién creada
     * seguiría con su lista de productos vacía en memoria aunque la base ya tenga productos apuntándole.
     */
    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private ResultActions deleteProduct(Long id) throws Exception {
        return mockMvc.perform(delete("/api/admin/products/" + id)
                .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token));
    }

    private ResultActions deleteCategory(Long id) throws Exception {
        return mockMvc.perform(delete("/api/admin/categories/" + id)
                .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token));
    }

    private ResultActions restore(String path) throws Exception {
        return mockMvc.perform(post(path + "/restore")
                .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token));
    }

    private ResultActions adminGet(String path) throws Exception {
        return mockMvc.perform(get(path).header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder productForm(
            org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder request,
            String name, String sku, Category category) {
        request.header("Host", hostHeader(store))
                .header("Authorization", "Bearer " + token)
                .param("productType", "simple")
                .param("name", name)
                .param("categoryId", String.valueOf(category.getId()))
                .param("active", "true")
                .param("isFeatured", "false")
                .param("isNew", "false")
                .param("sortOrder", "0")
                .param("isOnSale", "false")
                .param("sku", sku)
                .param("price", "19990")
                .param("stock", "5")
                .param("manageStock", "true");
        return request;
    }

    /** Una orden pagada con una línea del producto: lo que hace que ya no se pueda borrar. */
    private Order orderFor(Product product) {
        Order order = new Order();
        order.setStore(store);
        order.setOrderNumber("ORD-TEST-" + nextSeq());
        order.setCustomerEmail("comprador@test.local");
        order.setCustomerFirstName("Test");
        order.setCustomerLastName("Comprador");
        order.setSubtotal(BigDecimal.valueOf(1000));
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setShippingCost(BigDecimal.ZERO);
        order.setTaxAmount(BigDecimal.ZERO);
        order.setTotal(BigDecimal.valueOf(1000));
        order.setStatus(OrderStatus.PROCESSING);
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setFulfillmentStatus(FulfillmentStatus.UNFULFILLED);

        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setProduct(product);
        item.setProductName(product.getName());
        item.setProductSku(product.getSku());
        item.setQuantity(1);
        item.setPrice(BigDecimal.valueOf(1000));
        item.setSubtotal(BigDecimal.valueOf(1000));
        item.setTaxAmount(BigDecimal.ZERO);

        List<OrderItem> items = new ArrayList<>();
        items.add(item);
        order.setItems(items);
        return orderRepository.save(order);
    }
}
