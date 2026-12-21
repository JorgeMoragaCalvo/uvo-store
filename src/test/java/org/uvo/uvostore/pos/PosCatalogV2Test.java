package org.uvo.uvostore.pos;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.ProductSyncMapping;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.PosCategoryMappingRepository;
import org.uvo.uvostore.repository.PosConnectionKeyRepository;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.repository.ProductSyncMappingRepository;
import org.uvo.uvostore.security.UvoHmac;
import org.uvo.uvostore.support.IntegrationTestSupport;
import org.uvo.uvostore.support.PosSigning;
import org.uvo.uvostore.support.WithPosIntegration;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato v2 §5 y §10: los avisos {@code product.state} y {@code category.state}, y la carga inicial del asistente
 * de FrontPOS ({@code /api/sync/v2/catalog} y {@code /links}).
 */
@WithPosIntegration
class PosCatalogV2Test extends IntegrationTestSupport {

    @Autowired
    private PosConnectionRepository connectionRepository;
    @Autowired
    private PosConnectionKeyRepository keyRepository;
    @Autowired
    private ProductSyncMappingRepository mappingRepository;
    @Autowired
    private PosCategoryMappingRepository categoryMappingRepository;
    @Autowired
    private EntityManager entityManager;

    private Store store;
    private PosConnection connection;

    @BeforeEach
    void setUp() {
        store = createStore("v2cat");
        PosConnection c = new PosConnection();
        c.setStore(store);
        c.setCompanyName("Empresa POS");
        c.setCompanyId(nextSeq());
        c.setApiUrl("https://pos.test.local/api");
        c.setActive(true);
        connection = PosSigning.installKeys(keyRepository, connectionRepository.save(c));
    }

    @Test
    @DisplayName("Una categoría y un producto publicados del POS se crean en la tienda; uno no publicado se ignora")
    void stateCreatesPublishedProducts() throws Exception {
        mockMvc.perform(signed("/api/webhooks/pos/category-state", category(40, 10, "Café", true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ignored").value(false));
        mockMvc.perform(signed("/api/webhooks/pos/product-state", product(501, 11, "CAF-V2", 9990, 6, 40, true, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ignored").value(false));
        mockMvc.perform(signed("/api/webhooks/pos/product-state", product(502, 12, "TE-V2", 1990, 3, null, false, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ignored").value(true));
        flushClear();

        ProductSyncMapping mapping = mappingRepository.findByExternalIdAndCompanyId(501L, connection.getCompanyId())
                .orElseThrow();
        Product created = productRepository.findById(mapping.getProduct().getId()).orElseThrow();
        assertThat(created.getPrice()).isEqualByComparingTo("9990");
        assertThat(created.getStock()).isEqualTo(6);
        assertThat(created.getCategory().getName()).isEqualTo("Café");
        assertThat(mappingRepository.findByExternalIdAndCompanyId(502L, connection.getCompanyId())).isEmpty();
    }

    @Test
    @DisplayName("Un estado más nuevo cambia precio y oculta el producto; uno más viejo se ignora")
    void stateIsOrderedAndHides() throws Exception {
        mockMvc.perform(signed("/api/webhooks/pos/product-state", product(601, 20, "SKU-601", 1000, 5, null, true, null)))
                .andExpect(status().isOk());
        mockMvc.perform(signed("/api/webhooks/pos/product-state", product(601, 22, "SKU-601", 1500, 5, null, false, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ignored").value(false));
        mockMvc.perform(signed("/api/webhooks/pos/product-state", product(601, 21, "SKU-601", 900, 5, null, true, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ignored").value(true));
        flushClear();

        Long productId = mappingRepository.findByExternalIdAndCompanyId(601L, connection.getCompanyId()).orElseThrow()
                .getProduct().getId();
        Product product = productRepository.findById(productId).orElseThrow();
        assertThat(product.getPrice()).isEqualByComparingTo("1500");
        assertThat(product.isActive()).isFalse();
    }

    @Test
    @DisplayName("Carga inicial: el catálogo se lee por páginas, se simula y se vincula; los choques se informan")
    void initialLoadReadsAndLinks() throws Exception {
        Category category = createCategory(store, "Varios");
        Product a = createProduct(store, category, "Alfa", new BigDecimal("1000"));
        Product b = createProduct(store, category, "Beta", new BigDecimal("2000"));
        String refA = "uvostore:" + store.getId() + ":product:" + a.getId();
        String refB = "uvostore:" + store.getId() + ":product:" + b.getId();

        mockMvc.perform(signed("/api/sync/v2/catalog", "{\"cursor\":null,\"limit\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].client_ref").value(refA))
                .andExpect(jsonPath("$.data[0].sku").value(a.getSku()))
                .andExpect(jsonPath("$.data[0].price").value(1000))
                .andExpect(jsonPath("$.data[0].linked_product_id").doesNotExist())
                .andExpect(jsonPath("$.next_cursor").value(String.valueOf(a.getId())));
        mockMvc.perform(signed("/api/sync/v2/catalog", "{\"cursor\":\"" + a.getId() + "\",\"limit\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].client_ref").value(refB))
                .andExpect(jsonPath("$.next_cursor").doesNotExist());

        String pairs = """
                {"dry_run":%s,"links":[{"client_ref":"%s","product_id":901},{"client_ref":"%s","product_id":901},\
                {"client_ref":"uvostore:999999:product:1","product_id":902}]}""";
        mockMvc.perform(signed("/api/sync/v2/links", pairs.formatted("true", refA, refB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].status").value("WOULD_LINK"))
                .andExpect(jsonPath("$.results[1].status").value("CONFLICT"))
                .andExpect(jsonPath("$.results[2].status").value("CONFLICT"));
        flushClear();
        assertThat(mappingRepository.findByExternalIdAndCompanyId(901L, connection.getCompanyId())).isEmpty();

        mockMvc.perform(signed("/api/sync/v2/links", pairs.formatted("false", refA, refB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].status").value("LINKED"));
        mockMvc.perform(signed("/api/sync/v2/links",
                        "{\"dry_run\":false,\"links\":[{\"client_ref\":\"" + refA + "\",\"product_id\":901}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].status").value("ALREADY_LINKED"));
        flushClear();
        assertThat(mappingRepository.findByExternalIdAndCompanyId(901L, connection.getCompanyId()).orElseThrow()
                .getProduct().getId()).isEqualTo(a.getId());

        // El primer product.state de ese Producto trae los valores del POS: el mapeo nació sin versión.
        mockMvc.perform(signed("/api/webhooks/pos/product-state", product(901, 30, a.getSku(), 1290, 2, null, true, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ignored").value(false));
        flushClear();
        assertThat(productRepository.findById(a.getId()).orElseThrow().getPrice()).isEqualByComparingTo("1290");

        mockMvc.perform(signed("/api/sync/v2/catalog", "{}"))
                .andExpect(jsonPath("$.data[0].linked_product_id").value(901));
    }

    @Test
    @DisplayName("Un product.state con el client_ref de un producto propio lo vincula en vez de duplicarlo")
    void clientRefLinksOwnProduct() throws Exception {
        Product own = createProduct(store, null, "Propio", new BigDecimal("5000"));
        String ref = "uvostore:" + store.getId() + ":product:" + own.getId();
        mockMvc.perform(signed("/api/webhooks/pos/product-state", product(701, 40, own.getSku(), 4500, 1, null, true, ref)))
                .andExpect(status().isOk());
        flushClear();
        assertThat(mappingRepository.findByExternalIdAndCompanyId(701L, connection.getCompanyId()).orElseThrow()
                .getProduct().getId()).isEqualTo(own.getId());
        assertThat(productRepository.findById(own.getId()).orElseThrow().getPrice()).isEqualByComparingTo("4500");
    }

    @Test
    @DisplayName("Una ruta v1 con contrato 2 sigue siendo 400 UNSUPPORTED_CONTRACT")
    void contractTwoOnlyOnV2Routes() throws Exception {
        mockMvc.perform(PosSigning.signedPost("/api/sync/product", "{}", String.valueOf(connection.getCompanyId()),
                        PosSigning.inboundKeyId(connection), PosSigning.inboundSecret(connection), now(),
                        UvoHmac.newNonce(), "2"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_CONTRACT"));
    }

    // ------------------------------------------------------------------------ apoyo

    private org.springframework.test.web.servlet.RequestBuilder signed(String path, String body) {
        return PosSigning.signedPost(path, body, String.valueOf(connection.getCompanyId()),
                PosSigning.inboundKeyId(connection), PosSigning.inboundSecret(connection), now(), UvoHmac.newNonce(),
                "2");
    }

    private String product(long id, long version, String sku, long price, long stock, Integer categoryId,
                           boolean published, String clientRef) {
        return """
                {"event":"product.state","company_id":%d,"data":{"product_id":%d,"version":%d,"sku":"%s",\
                "barcode":null,"name":"Producto %d","price":%d,"tax_exempt":false,"kind":"STOCK","stock_web":%d,\
                "category_id":%s,"active":true,"published":%s,"client_ref":%s}}"""
                .formatted(connection.getCompanyId(), id, version, sku, id, price, stock,
                        categoryId == null ? "null" : categoryId, published,
                        clientRef == null ? "null" : "\"" + clientRef + "\"");
    }

    private String category(long id, long version, String name, boolean active) {
        return """
                {"event":"category.state","company_id":%d,"data":{"category_id":%d,"version":%d,"name":"%s",\
                "active":%s}}""".formatted(connection.getCompanyId(), id, version, name, active);
    }

    private void flushClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }
}
