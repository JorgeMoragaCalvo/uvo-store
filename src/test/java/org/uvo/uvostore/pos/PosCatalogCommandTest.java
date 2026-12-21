package org.uvo.uvostore.pos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.pos.PosCatalogCommand;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.ProductSyncMapping;
import org.uvo.uvostore.entity.pos.enums.PosLinkState;
import org.uvo.uvostore.entity.pos.enums.SyncDirection;
import org.uvo.uvostore.entity.pos.enums.SyncStatus;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.repository.PosCatalogCommandRepository;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.repository.ProductSyncMappingRepository;
import org.uvo.uvostore.service.outbox.OutboxResult;
import org.uvo.uvostore.service.outbox.PosCatalogCommandHandler;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosCatalogCommandService;
import org.uvo.uvostore.service.pos.PosCommandResponse;
import org.uvo.uvostore.service.pos.PosCatalogSnapshot;
import org.uvo.uvostore.service.pos.PosReconciliationService;
import org.uvo.uvostore.service.pos.PosReconciliationSummary;
import org.uvo.uvostore.support.IntegrationTestSupport;
import org.uvo.uvostore.support.WithPosIntegration;

/**
 * F4 (S2, S3; contrato v2 §6, plan §3.2). La edición desde el panel del nombre, el SKU y el precio de un producto del
 * POS: viaja como comando con la versión que vio el administrador, la tienda la escribe cuando el POS confirma, y un
 * conflicto se funde por campo o lo resuelve una persona.
 *
 * <p>El POS es un {@code @MockitoBean}. Las pruebas corren en una transacción que se deshace, así que el intento
 * directo del controlador no alcanza la fila (su reclamo va en una transacción aparte); cada prueba entrega la fila
 * llamando al handler, como lo haría el despachador.
 */
@WithPosIntegration
class PosCatalogCommandTest extends IntegrationTestSupport {

    private static final long EXTERNAL_ID = 501L;

    @MockitoBean
    private PosClient posClient;

    @Autowired
    private PosConnectionRepository connectionRepository;
    @Autowired
    private ProductSyncMappingRepository mappingRepository;
    @Autowired
    private PosCatalogCommandRepository commandRepository;
    @Autowired
    private OutboxMessageRepository outboxRepository;
    @Autowired
    private PosCatalogCommandHandler handler;
    @Autowired
    private jakarta.persistence.EntityManager entityManager;
    @Autowired
    private org.uvo.uvostore.repository.PosCategoryMappingRepository categoryMappingRepository;
    @Autowired
    private org.uvo.uvostore.repository.ProductVariationRepository variationRepository;
    @Autowired
    private PosReconciliationService reconciliation;
    @Autowired
    private org.uvo.uvostore.repository.ProductVariationSyncMappingRepository variantMappingRepository;

    private Store store;
    private Category category;
    private PosConnection connection;
    private Product product;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        store = createStore("poscmd");
        category = createCategory(store, "Cafés");
        PosConnection c = new PosConnection();
        c.setStore(store);
        c.setCompanyName("Empresa POS");
        c.setCompanyId(nextSeq());
        c.setApiUrl("https://pos.test.local/api");
        c.setActive(true);
        c.setLinkState(PosLinkState.ACTIVA);
        c.setContract((short) 2);
        c.setScopes("catalog:write,orders:read,stock:adjust");
        connection = connectionRepository.save(c);

        product = createProduct(store, category, "Café", new BigDecimal("1000"));
        product.setSku("CAF-1");
        product = productRepository.save(product);
        ProductSyncMapping mapping = new ProductSyncMapping();
        mapping.setProduct(product);
        mapping.setExternalId(EXTERNAL_ID);
        mapping.setExternalSku("CAF-1");
        mapping.setCompanyId(connection.getCompanyId());
        mapping.setSyncStatus(SyncStatus.ACTIVE);
        mapping.setSyncDirection(SyncDirection.FROM_POS);
        mapping.setSyncPrice(true);
        mapping.setSyncStock(true);
        mapping.setSyncName(true);
        mapping.setSyncDescription(false);
        mapping.setCatalogVersion(20L);
        mappingRepository.save(mapping);
        token = loginAdmin(store, createAdmin(store, "poscmd"));
        flushClear();
    }

    @Test
    @DisplayName("Con la conexión v2 y el permiso, nombre, SKU, precio y publicación van por comando; el stock sigue bloqueado")
    void ownershipOffersCommandFields() throws Exception {
        ownership(token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commandFields.length()").value(4))
                .andExpect(jsonPath("$.lockedFields").value(org.hamcrest.Matchers.containsInAnyOrder("stock",
                        "manageStock")))
                .andExpect(jsonPath("$.command").doesNotExist());

        // Sin pos_catalog.manage, todo sigue como en POS-2.
        String restricted = loginAdmin(store, createAdminWithPermissions(store, "poscmd-no", "products.view",
                "products.manage"));
        ownership(restricted)
                .andExpect(jsonPath("$.commandFields.length()").value(0))
                .andExpect(jsonPath("$.lockedFields.length()").value(6));
        Map<String, String> fields = formFields();
        fields.put("price", "1200");
        update(restricted, fields).andExpect(status().isBadRequest());
        assertThat(commandRepository.findAll()).noneMatch(cmd -> cmd.getProduct().getId().equals(product.getId()));
    }

    @Test
    @DisplayName("Editar el precio deja un comando; la tienda lo escribe cuando el POS lo confirma")
    void editIsAppliedWhenThePosConfirms() throws Exception {
        Map<String, String> fields = formFields();
        fields.put("price", "1200");
        update(token, fields).andExpect(status().isOk());
        flushClear();

        // La vitrina sigue con el valor confirmado.
        assertThat(productRepository.findById(product.getId()).orElseThrow().getPrice()).isEqualByComparingTo("1000");
        PosCatalogCommand command = onlyCommand();
        assertThat(command.getStatus()).isEqualTo(PosCatalogCommand.Status.PENDING);
        assertThat(command.getBaseVersion()).isEqualTo(20L);
        assertThat(command.getChanges()).containsOnlyKeys("price");
        OutboxMessage message = outboxOf(command);
        assertThat(message.getType()).isEqualTo(OutboxType.POS_CATALOG_COMMAND);
        assertThat(message.getPayload()).contains("\"base_version\":20").contains("\"price\":1200")
                .contains("\"command_id\":\"" + command.getCommandId() + "\"").doesNotContain("\"name\"");
        assertThat(auditRows(store, "PRODUCT_PRICE_UPDATE")).isNotEmpty();
        ownership(token).andExpect(jsonPath("$.command.status").value("PENDING"))
                .andExpect(jsonPath("$.commandFields.length()").value(0));

        when(posClient.sendCatalogCommand(any(), eq("PATCH"), eq("products/" + EXTERNAL_ID),
                eq(command.getCommandId()), anyString()))
                .thenReturn(applied(state(25, "Café", "CAF-1", 1200)));
        OutboxResult result = handler.handle(message);
        flushClear();

        assertThat(result.outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        assertThat(productRepository.findById(product.getId()).orElseThrow().getPrice()).isEqualByComparingTo("1200");
        assertThat(commandRepository.findById(command.getId()).orElseThrow().getStatus())
                .isEqualTo(PosCatalogCommand.Status.APPLIED);
        assertThat(mapping().getCatalogVersion()).isEqualTo(25L);
        ownership(token).andExpect(jsonPath("$.command").doesNotExist())
                .andExpect(jsonPath("$.commandFields.length()").value(4));
    }

    @Test
    @DisplayName("Conflicto en otro campo: la tienda toma el estado del POS y reenvía sola su cambio")
    void conflictOnOtherFieldsIsMergedAutomatically() throws Exception {
        Map<String, String> fields = formFields();
        fields.put("price", "1200");
        update(token, fields).andExpect(status().isOk());
        flushClear();
        PosCatalogCommand first = onlyCommand();

        // Entretanto, en el POS cambiaron el nombre.
        when(posClient.sendCatalogCommand(any(), eq("PATCH"), anyString(), eq(first.getCommandId()), anyString()))
                .thenReturn(conflict(state(30, "Café molido", "CAF-1", 1000)));
        assertThat(handler.handle(outboxOf(first)).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        flushClear();

        assertThat(productRepository.findById(product.getId()).orElseThrow().getName()).isEqualTo("Café molido");
        assertThat(commandRepository.findById(first.getId()).orElseThrow().getStatus())
                .isEqualTo(PosCatalogCommand.Status.SUPERSEDED);
        PosCatalogCommand resent = pending();
        assertThat(resent.getBaseVersion()).isEqualTo(30L);
        assertThat(resent.getChanges()).containsEntry("price", 1200);
        assertThat(outboxOf(resent).getPayload()).contains("\"base_version\":30");
    }

    @Test
    @DisplayName("Conflicto en el mismo campo: espera a una persona, que elige su cambio o el del POS")
    void conflictOnTheSameFieldWaitsForAPerson() throws Exception {
        Map<String, String> fields = formFields();
        fields.put("price", "1200");
        update(token, fields).andExpect(status().isOk());
        flushClear();
        PosCatalogCommand first = onlyCommand();

        when(posClient.sendCatalogCommand(any(), eq("PATCH"), anyString(), eq(first.getCommandId()), anyString()))
                .thenReturn(conflict(state(30, "Café", "CAF-1", 1100)));
        handler.handle(outboxOf(first));
        flushClear();

        assertThat(productRepository.findById(product.getId()).orElseThrow().getPrice()).isEqualByComparingTo("1100");
        ownership(token)
                .andExpect(jsonPath("$.command.status").value("CONFLICT"))
                .andExpect(jsonPath("$.command.conflict.fields.price.mine").value(1200))
                .andExpect(jsonPath("$.command.conflict.fields.price.theirs").value(1100))
                .andExpect(jsonPath("$.command.conflict.fields.price.base").value(1000))
                .andExpect(jsonPath("$.commandFields.length()").value(0));

        // Mientras está en conflicto no se acepta otra edición del precio.
        fields = formFields();
        fields.put("price", "1300");
        update(token, fields).andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/admin/products/" + product.getId() + "/pos-commands/" + first.getId() + "/resolve")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"choices\":{\"price\":\"mine\"}}"))
                .andExpect(status().isOk());
        flushClear();
        assertThat(commandRepository.findById(first.getId()).orElseThrow().getStatus())
                .isEqualTo(PosCatalogCommand.Status.SUPERSEDED);
        PosCatalogCommand chosen = pending();
        assertThat(chosen.getBaseVersion()).isEqualTo(30L);
        assertThat(chosen.getChanges()).containsEntry("price", 1200);
    }

    @Test
    @DisplayName("Un rechazo del POS queda en el producto, y descartarlo deja lo del POS")
    void aRejectionIsShownAndCanBeDiscarded() throws Exception {
        Map<String, String> fields = formFields();
        fields.put("sku", "CAF-NUEVO");
        update(token, fields).andExpect(status().isOk());
        flushClear();
        PosCatalogCommand command = onlyCommand();
        assertThat(command.getChanges()).containsEntry("sku", "CAF-NUEVO");

        when(posClient.sendCatalogCommand(any(), eq("PATCH"), anyString(), eq(command.getCommandId()), anyString()))
                .thenReturn(new PosCommandResponse(PosCommandResponse.Outcome.REJECTED, 409, "SKU_TAKEN",
                        "El SKU ya lo usa otro producto", null, Map.of("product_id", 77), null));
        assertThat(handler.handle(outboxOf(command)).outcome()).isEqualTo(OutboxResult.Outcome.PERMANENT);
        flushClear();
        assertThat(productRepository.findById(product.getId()).orElseThrow().getSku()).isEqualTo("CAF-1");
        ownership(token).andExpect(jsonPath("$.command.status").value("REJECTED"))
                .andExpect(jsonPath("$.command.error").value(org.hamcrest.Matchers.containsString("SKU_TAKEN")))
                // Un rechazo no bloquea: la persona puede corregir y volver a guardar.
                .andExpect(jsonPath("$.commandFields.length()").value(4));

        mockMvc.perform(post("/api/admin/products/" + product.getId() + "/pos-commands/" + command.getId() + "/discard")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.command").doesNotExist());
    }

    @Test
    @DisplayName("Sin respuesta del POS se reintenta; un comando ya resuelto no sale")
    void noAnswerIsRetriedAndResolvedCommandsAreSkipped() throws Exception {
        Map<String, String> fields = formFields();
        fields.put("name", "Café de grano");
        update(token, fields).andExpect(status().isOk());
        flushClear();
        PosCatalogCommand command = onlyCommand();
        OutboxMessage message = outboxOf(command);

        when(posClient.sendCatalogCommand(any(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(PosCommandResponse.retry("Sin respuesta del POS: timeout"));
        assertThat(handler.handle(message).outcome()).isEqualTo(OutboxResult.Outcome.RETRYABLE);
        assertThat(commandRepository.findById(command.getId()).orElseThrow().getStatus())
                .isEqualTo(PosCatalogCommand.Status.PENDING);

        command = commandRepository.findById(command.getId()).orElseThrow();
        command.setStatus(PosCatalogCommand.Status.DISCARDED);
        flushClear();
        org.mockito.Mockito.clearInvocations(posClient);
        assertThat(handler.handle(message).outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
        verify(posClient, never()).sendCatalogCommand(any(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("S6: ajustar stock manda un movimiento con motivo; el stock lo escribe la respuesta del POS")
    void stockAdjustmentIsAMovement() throws Exception {
        mockMvc.perform(get("/api/admin/products/pos-capabilities").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.createProducts").value(true))
                .andExpect(jsonPath("$.adjustStock").value(true));
        ownership(token).andExpect(jsonPath("$.canAdjustStock").value(true))
                .andExpect(jsonPath("$.canPublish").value(false));

        adjust("{\"delta\":-1,\"reason\":\"OTRO\"}").andExpect(status().isBadRequest());
        adjust("{\"delta\":-2,\"reason\":\"MERMA\",\"note\":\"Bolsa rota\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.command.kind").value("STOCK_ADJUST"))
                .andExpect(jsonPath("$.command.status").value("PENDING"));
        flushClear();
        PosCatalogCommand command = onlyCommand();
        assertThat(outboxOf(command).getPayload()).contains("\"product_id\":" + EXTERNAL_ID)
                .contains("\"delta\":-2").contains("\"reason\":\"MERMA\"").doesNotContain("base_version");
        // El stock de la tienda no se toca hasta que el POS responde.
        assertThat(productRepository.findById(product.getId()).orElseThrow().getStock()).isEqualTo(10);

        when(posClient.sendCatalogCommand(any(), eq("POST"), eq("stock/adjustments"), eq(command.getCommandId()),
                anyString())).thenReturn(applied(state(26, "Café", "CAF-1", 1000, 8)));
        assertThat(handler.handle(outboxOf(command)).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        flushClear();
        assertThat(productRepository.findById(product.getId()).orElseThrow().getStock()).isEqualTo(8);

        // Un recuento lleva la versión; si el producto cambió después de contar, queda rechazado.
        adjust("{\"delta\":3,\"reason\":\"RECUENTO\"}").andExpect(status().isOk());
        flushClear();
        PosCatalogCommand recount = pending();
        assertThat(outboxOf(recount).getPayload()).contains("\"base_version\":26");
        when(posClient.sendCatalogCommand(any(), eq("POST"), eq("stock/adjustments"), eq(recount.getCommandId()),
                anyString())).thenReturn(conflict(state(27, "Café", "CAF-1", 1000, 6)));
        handler.handle(outboxOf(recount));
        flushClear();
        PosCatalogCommand rejected = commandRepository.findById(recount.getId()).orElseThrow();
        assertThat(rejected.getStatus()).isEqualTo(PosCatalogCommand.Status.REJECTED);
        assertThat(rejected.getError()).contains("vuelve a contar");
        assertThat(productRepository.findById(product.getId()).orElseThrow().getStock()).isEqualTo(6);
    }

    @Test
    @DisplayName("S4: un producto solo de la tienda se crea en el POS con su stock y queda vinculado")
    void publishProductLinksIt() throws Exception {
        org.uvo.uvostore.entity.pos.PosCategoryMapping categoryMapping = new org.uvo.uvostore.entity.pos.PosCategoryMapping();
        categoryMapping.setCompanyId(connection.getCompanyId());
        categoryMapping.setExternalId(40L);
        categoryMapping.setCategory(categoryRepository.findById(category.getId()).orElseThrow());
        categoryMappingRepository.save(categoryMapping);
        Product own = createProduct(store, categoryRepository.findById(category.getId()).orElseThrow(), "Taza",
                new BigDecimal("4990"));
        own.setStock(3);
        productRepository.save(own);
        flushClear();

        ownershipOf(own).andExpect(jsonPath("$.canPublish").value(true));
        mockMvc.perform(post("/api/admin/products/" + own.getId() + "/pos-publish").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.command.kind").value("PRODUCT_CREATE"))
                .andExpect(jsonPath("$.canPublish").value(false));
        flushClear();
        PosCatalogCommand command = commandRepository.findAll().stream()
                .filter(c -> c.getProduct() != null && c.getProduct().getId().equals(own.getId())).findFirst().orElseThrow();
        assertThat(outboxOf(command).getPayload())
                .contains("\"client_ref\":\"uvostore:" + store.getId() + ":product:" + own.getId() + "\"")
                .contains("\"category_id\":40").contains("\"initial_stock\":3").contains("\"price\":4990");

        Map<String, Object> created = state(5, own.getName(), own.getSku(), 4990, 3);
        created.put("product_id", 777L);
        when(posClient.sendCatalogCommand(any(), eq("POST"), eq("products"), eq(command.getCommandId()), anyString()))
                .thenReturn(applied(created));
        assertThat(handler.handle(outboxOf(command)).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        flushClear();
        ProductSyncMapping link = mappingRepository.findByExternalIdAndCompanyId(777L, connection.getCompanyId())
                .orElseThrow();
        assertThat(link.getProduct().getId()).isEqualTo(own.getId());
        assertThat(link.getCatalogVersion()).isEqualTo(5L);
        assertThat(productRepository.findById(own.getId()).orElseThrow().getStock()).isEqualTo(3);
    }

    @Test
    @DisplayName("S4: una categoría con el nombre de una del POS queda vinculada a esa")
    void publishCategoryLinksAnExistingOne() throws Exception {
        mockMvc.perform(get("/api/admin/categories/" + category.getId() + "/pos-link").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.linked").value(false)).andExpect(jsonPath("$.canPublish").value(true));
        mockMvc.perform(post("/api/admin/categories/" + category.getId() + "/pos-publish")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        flushClear();
        PosCatalogCommand command = commandRepository.findAll().stream()
                .filter(c -> c.getCategory() != null && c.getCategory().getId().equals(category.getId()))
                .findFirst().orElseThrow();
        assertThat(outboxOf(command).getPayload())
                .contains("\"client_ref\":\"uvostore:" + store.getId() + ":category:" + category.getId() + "\"");

        when(posClient.sendCatalogCommand(any(), eq("POST"), eq("categories"), eq(command.getCommandId()), anyString()))
                .thenReturn(new PosCommandResponse(PosCommandResponse.Outcome.REJECTED, 409, "CATEGORY_EXISTS",
                        "Ya hay una categoria activa con ese nombre", null, Map.of("category_id", 55), null));
        assertThat(handler.handle(outboxOf(command)).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        flushClear();
        assertThat(categoryMappingRepository.findByCompanyIdAndExternalId(connection.getCompanyId(), 55L).orElseThrow()
                .getCategory().getId()).isEqualTo(category.getId());
        mockMvc.perform(get("/api/admin/categories/" + category.getId() + "/pos-link").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.linked").value(true)).andExpect(jsonPath("$.canPublish").value(false));
    }

    @Test
    @DisplayName("Categoría vinculada: el nombre se pide al POS y se escribe con su respuesta; un choque se rechaza")
    void linkedCategoryNameGoesThroughThePos() throws Exception {
        linkCategory(category, 60L, 30L);
        String before = category.getName();
        flushClear();

        // La tienda conserva el nombre hasta que el POS lo confirma.
        editCategory(category.getId(), "Café de grano").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(before));
        flushClear();
        PosCatalogCommand command = categoryCommand(category.getId());
        assertThat(command.getKind()).isEqualTo(PosCatalogCommand.Kind.CATEGORY_EDIT);
        assertThat(outboxOf(command).getPayload()).contains("\"base_version\":30")
                .contains("\"name\":\"Café de grano\"").doesNotContain("\"active\"");
        assertThat(PosCatalogCommandService.route(command)).containsExactly("PATCH", "categories/60");

        when(posClient.sendCatalogCommand(any(), eq("PATCH"), eq("categories/60"), eq(command.getCommandId()),
                anyString())).thenReturn(applied(Map.of("category_id", 60, "version", 31, "name", "Café de grano",
                "active", true)));
        assertThat(handler.handle(outboxOf(command)).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        flushClear();
        assertThat(categoryRepository.findById(category.getId()).orElseThrow().getName()).isEqualTo("Café de grano");

        // Otro cambio sobre una versión vieja: se toma el estado del POS y el cambio queda rechazado para revisarlo.
        editCategory(category.getId(), "Granos").andExpect(status().isOk());
        flushClear();
        PosCatalogCommand second = categoryCommand(category.getId());
        when(posClient.sendCatalogCommand(any(), eq("PATCH"), eq("categories/60"), eq(second.getCommandId()),
                anyString())).thenReturn(conflict(Map.of("category_id", 60, "version", 35, "name", "Cafetería",
                "active", true)));
        handler.handle(outboxOf(second));
        flushClear();
        assertThat(commandRepository.findById(second.getId()).orElseThrow().getStatus())
                .isEqualTo(PosCatalogCommand.Status.REJECTED);
        assertThat(categoryRepository.findById(category.getId()).orElseThrow().getName()).isEqualTo("Cafetería");
    }

    @Test
    @DisplayName("Categoría vinculada: «Eliminar» la descontinúa aquí y pide su baja en el POS")
    void deletingALinkedCategorySendsItsBaja() throws Exception {
        Category empty = createCategory(store, "Temporada");
        linkCategory(empty, 61L, 12L);
        flushClear();

        mockMvc.perform(delete("/api/admin/categories/" + empty.getId()).header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));
        flushClear();
        assertThat(categoryRepository.findById(empty.getId())).isPresent();
        PosCatalogCommand command = categoryCommand(empty.getId());
        assertThat(outboxOf(command).getPayload()).contains("\"active\":false").contains("\"base_version\":12");
    }

    @Test
    @DisplayName("La lista muestra qué productos están en UvoPOS y cuáles tienen un cambio pendiente")
    void listShowsSyncStatus() throws Exception {
        Product own = createProduct(store, categoryRepository.findById(category.getId()).orElseThrow(), "Taza",
                new BigDecimal("4990"));
        Map<String, String> fields = formFields();
        fields.put("name", "Café de altura");
        update(token, fields).andExpect(status().isOk());
        flushClear();

        mockMvc.perform(get("/api/admin/products/pos-sync-status").param("ids", product.getId() + "," + own.getId())
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.productId == " + product.getId() + ")].linked").value(true))
                .andExpect(jsonPath("$[?(@.productId == " + product.getId() + ")].commandStatus").value("PENDING"))
                .andExpect(jsonPath("$[?(@.productId == " + own.getId() + ")].linked").value(false));
    }

    @Test
    @DisplayName("Eliminar y restaurar un producto vinculado piden la baja y la reactivación en el POS")
    void discontinueAndReactivateGoToThePos() throws Exception {
        mockMvc.perform(delete("/api/admin/products/" + product.getId()).header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("DISCONTINUED"));
        flushClear();
        PosCatalogCommand baja = pending();
        assertThat(baja.getKind()).isEqualTo(PosCatalogCommand.Kind.PRODUCT_DISCONTINUE);
        assertThat(PosCatalogCommandService.route(baja)).containsExactly("POST", "products/" + EXTERNAL_ID + "/discontinue");
        Map<String, Object> hidden = state(21, "Café", "CAF-1", 1000);
        hidden.put("active", false);
        when(posClient.sendCatalogCommand(any(), eq("POST"), eq("products/" + EXTERNAL_ID + "/discontinue"),
                eq(baja.getCommandId()), anyString())).thenReturn(applied(hidden));
        assertThat(handler.handle(outboxOf(baja)).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        flushClear();

        mockMvc.perform(post("/api/admin/products/" + product.getId() + "/restore").header("Host", hostHeader(store))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        flushClear();
        PosCatalogCommand alta = pending();
        assertThat(alta.getKind()).isEqualTo(PosCatalogCommand.Kind.PRODUCT_REACTIVATE);
        assertThat(PosCatalogCommandService.route(alta)).containsExactly("POST", "products/" + EXTERNAL_ID + "/reactivate");
    }

    @Test
    @DisplayName("Variante vinculada: el SKU y el precio van al POS; el stock se ajusta con motivo")
    void linkedVariantIsEditedThroughThePos() throws Exception {
        Product variable = createProduct(store, categoryRepository.findById(category.getId()).orElseThrow(), "Polera",
                new BigDecimal("9990"));
        variable.setProductType(org.uvo.uvostore.entity.catalog.enums.ProductType.VARIABLE);
        productRepository.save(variable);
        org.uvo.uvostore.entity.catalog.ProductVariation talla = new org.uvo.uvostore.entity.catalog.ProductVariation();
        talla.setStore(store);
        talla.setProduct(variable);
        talla.setSku("POL-M");
        talla.setPrice(BigDecimal.valueOf(9990));
        talla.setStock(5);
        variationRepository.save(talla);
        ProductSyncMapping parent = new ProductSyncMapping();
        parent.setProduct(variable);
        parent.setExternalId(900L);
        parent.setExternalSku("POL");
        parent.setCompanyId(connection.getCompanyId());
        parent.setSyncStatus(SyncStatus.ACTIVE);
        parent.setSyncDirection(org.uvo.uvostore.entity.pos.enums.SyncDirection.FROM_POS);
        parent.setSyncStock(true);
        parent.setSyncPrice(true);
        parent.setSyncName(true);
        mappingRepository.save(parent);
        org.uvo.uvostore.entity.pos.ProductVariationSyncMapping link = new org.uvo.uvostore.entity.pos.ProductVariationSyncMapping();
        link.setMapping(parent);
        link.setVariation(talla);
        link.setExternalVariantId(901L);
        link.setExternalSku("POL-M");
        link.setCompanyId(connection.getCompanyId());
        link.setPosVersion(40L);
        variantMappingRepository.save(link);
        flushClear();

        mockMvc.perform(get("/api/admin/products/" + variable.getId() + "/variations/pos-commands")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$[0].canEdit").value(true)).andExpect(jsonPath("$[0].canAdjustStock").value(true));

        mockMvc.perform(post("/api/admin/products/" + variable.getId() + "/variations/" + talla.getId() + "/pos-edit")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"sku\":\"POL-M2\",\"price\":11990}"))
                .andExpect(status().isOk());
        flushClear();
        PosCatalogCommand edit = commandRepository.findAll().stream()
                .filter(c -> c.getVariation() != null && c.getStatus() == PosCatalogCommand.Status.PENDING)
                .findFirst().orElseThrow();
        assertThat(PosCatalogCommandService.route(edit)).containsExactly("PATCH", "products/901");
        assertThat(outboxOf(edit).getPayload()).contains("\"base_version\":40").contains("\"sku\":\"POL-M2\"")
                .contains("\"price\":11990");
        // La variante no cambia hasta que el POS lo confirma.
        assertThat(variationRepository.findById(talla.getId()).orElseThrow().getSku()).isEqualTo("POL-M");

        Map<String, Object> confirmed = state(41, "Polera M", "POL-M2", 11990, 5);
        confirmed.put("product_id", 901L);
        when(posClient.sendCatalogCommand(any(), eq("PATCH"), eq("products/901"), eq(edit.getCommandId()), anyString()))
                .thenReturn(applied(confirmed));
        assertThat(handler.handle(outboxOf(edit)).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        flushClear();
        var updated = variationRepository.findById(talla.getId()).orElseThrow();
        assertThat(updated.getSku()).isEqualTo("POL-M2");
        assertThat(updated.getPrice()).isEqualByComparingTo("11990");

        mockMvc.perform(post("/api/admin/products/" + variable.getId() + "/variations/" + talla.getId()
                                + "/pos-stock-adjustments")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"delta\":-1,\"reason\":\"MERMA\"}"))
                .andExpect(status().isOk());
        flushClear();
        PosCatalogCommand adjust = commandRepository.findAll().stream()
                .filter(c -> c.getKind() == PosCatalogCommand.Kind.STOCK_ADJUST && c.getVariation() != null)
                .findFirst().orElseThrow();
        assertThat(outboxOf(adjust).getPayload()).contains("\"product_id\":901").contains("\"delta\":-1");
    }

    @Test
    @DisplayName("S9: la conciliación v2 aplica los cambios perdidos, corrige la visibilidad y avanza el cursor")
    void v2ReconciliationCatchesUp() {
        enableReconciliation();
        Map<String, Object> linked = state(25, "Café", "CAF-1", 1500);
        Map<String, Object> unlinked = state(3, "Té verde", "TE-1", 2000);
        unlinked.put("product_id", 777L);
        when(posClient.readChanges(any(), eq("products"), eq(0L), anyInt()))
                .thenReturn(changes(List.of(linked, unlinked), 30));
        when(posClient.readChanges(any(), eq("categories"), anyLong(), anyInt())).thenReturn(changes(List.of(), 0));
        // La lectura dice que el producto no se publica.
        when(posClient.readCatalog(any(), any())).thenAnswer(inv -> new PosCatalogSnapshot(Map.of(EXTERNAL_ID,
                new PosCatalogSnapshot.Row(EXTERNAL_ID, "CAF-1", 25L, 10, new BigDecimal("1500"), "Café", false, true,
                        false)), java.util.Set.of(), null));

        PosReconciliationSummary summary = reconciliation.reconcileStore(store);
        flushClear();

        assertThat(summary.changesApplied()).isEqualTo(1);
        Product reloaded = productRepository.findById(product.getId()).orElseThrow();
        assertThat(reloaded.getPrice()).isEqualByComparingTo("1500");
        assertThat(reloaded.isActive()).isFalse();
        // La primera lectura no crea de golpe lo que no estaba vinculado.
        assertThat(mappingRepository.findByExternalIdAndCompanyId(777L, connection.getCompanyId())).isEmpty();
        assertThat(connectionRepository.findById(connection.getId()).orElseThrow().getProductsChangesAfter())
                .isEqualTo(30L);
    }

    @Test
    @DisplayName("S9: un cambio sin respuesta se cierra preguntándole al POS, y su fila fallida queda resuelta")
    void stuckCommandIsResolvedByAskingThePos() throws Exception {
        enableReconciliation();
        Map<String, String> fields = formFields();
        fields.put("price", "1200");
        update(token, fields).andExpect(status().isOk());
        flushClear();
        PosCatalogCommand command = pending();
        jdbcTemplate.update("update outbox_messages set status = 'FAILED' where dedup_key = ?",
                "poscmd:" + command.getCommandId());
        when(posClient.readChanges(any(), anyString(), anyLong(), anyInt())).thenReturn(changes(List.of(), 20));
        when(posClient.readCatalog(any(), any())).thenAnswer(inv -> new PosCatalogSnapshot(Map.of(EXTERNAL_ID,
                new PosCatalogSnapshot.Row(EXTERNAL_ID, "CAF-1", 21L, 10, new BigDecimal("1200"), null, false)),
                java.util.Set.of(), null));
        when(posClient.queryCommand(any(), eq(command.getCommandId()))).thenReturn(Map.of("status", "APPLIED",
                "response", Map.of("command_id", command.getCommandId(), "state", state(21, "Café", "CAF-1", 1200))));

        PosReconciliationSummary summary = reconciliation.reconcileStore(store);
        flushClear();

        assertThat(summary.commandsResolved()).isEqualTo(1);
        assertThat(commandRepository.findById(command.getId()).orElseThrow().getStatus())
                .isEqualTo(PosCatalogCommand.Status.APPLIED);
        assertThat(productRepository.findById(product.getId()).orElseThrow().getPrice()).isEqualByComparingTo("1200");
        assertThat(outboxOf(command).getStatus()).isNotEqualTo(org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED);
    }

    // ------------------------------------------------------------------------------------- apoyo

    @Test
    @DisplayName("F6. «Activo» de un producto v2 viaja a UvoPOS como published; sin el permiso se rechaza")
    void publicationGoesThroughThePos() throws Exception {
        // El interruptor de la lista: deja un comando y la tienda no cambia todavía.
        toggle(token).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
        flushClear();
        assertThat(productRepository.findById(product.getId()).orElseThrow().isActive()).isTrue();
        PosCatalogCommand command = onlyCommand();
        assertThat(command.getChanges()).containsOnlyKeys("published").containsEntry("published", false);
        assertThat(command.getBaseValues()).containsEntry("published", true);
        OutboxMessage message = outboxOf(command);
        assertThat(message.getPayload()).contains("\"published\":false").contains("\"base_version\":20");

        // El POS lo confirma sin publicar: la tienda lo oculta.
        Map<String, Object> hidden = state(26, "Café", "CAF-1", 1000);
        hidden.put("published", false);
        when(posClient.sendCatalogCommand(any(), eq("PATCH"), eq("products/" + EXTERNAL_ID),
                eq(command.getCommandId()), anyString())).thenReturn(applied(hidden));
        assertThat(handler.handle(message).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        flushClear();
        assertThat(productRepository.findById(product.getId()).orElseThrow().isActive()).isFalse();
        assertThat(commandRepository.findById(command.getId()).orElseThrow().getStatus())
                .isEqualTo(PosCatalogCommand.Status.APPLIED);

        // El formulario hace lo mismo con el campo «Activo».
        Map<String, String> fields = formFields();
        fields.put("active", "true");
        update(token, fields).andExpect(status().isOk());
        flushClear();
        assertThat(productRepository.findById(product.getId()).orElseThrow().isActive()).isFalse();
        assertThat(pending().getChanges()).containsOnlyKeys("published").containsEntry("published", true);

        // Sin pos_catalog.manage no se cambia por ningún lado: antes, la tienda lo cambiaba sola y la conciliación lo
        // revertía sin avisar.
        String restricted = loginAdmin(store, createAdminWithPermissions(store, "poscmd-pub", "products.view",
                "products.manage"));
        toggle(restricted).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("publicación")));
        update(restricted, fields).andExpect(status().isBadRequest());
        flushClear();
        assertThat(productRepository.findById(product.getId()).orElseThrow().isActive()).isFalse();
        assertThat(commandsOfProduct()).hasSize(2);
    }

    @Test
    @DisplayName("F6. Con un vínculo v1 la publicación sigue siendo de la tienda")
    void v1LinkKeepsPublicationInTheStore() throws Exception {
        PosConnection v1 = connectionRepository.findById(connection.getId()).orElseThrow();
        v1.setContract((short) 1);
        connectionRepository.save(v1);
        flushClear();

        toggle(token).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        flushClear();
        assertThat(productRepository.findById(product.getId()).orElseThrow().isActive()).isFalse();
        assertThat(commandsOfProduct()).isEmpty();
    }

    private ResultActions toggle(String bearer) throws Exception {
        return mockMvc.perform(post("/api/admin/products/" + product.getId() + "/toggle-active")
                .header("Host", hostHeader(store)).header("Authorization", "Bearer " + bearer));
    }

    private void enableReconciliation() {
        setSetting(store, "pos_sync_enabled", "true");
        PosConnection c = connectionRepository.findById(connection.getId()).orElseThrow();
        c.setScopes("catalog:read,catalog:write,orders:read,stock:adjust");
        connectionRepository.save(c);
    }

    private static Map<String, Object> changes(List<Map<String, Object>> data, long next) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("data", data);
        body.put("next_after_version", next);
        body.put("has_more", false);
        return body;
    }

    private void linkCategory(Category target, long externalId, long version) {
        org.uvo.uvostore.entity.pos.PosCategoryMapping mapping = new org.uvo.uvostore.entity.pos.PosCategoryMapping();
        mapping.setCompanyId(connection.getCompanyId());
        mapping.setExternalId(externalId);
        mapping.setCategory(categoryRepository.findById(target.getId()).orElseThrow());
        mapping.setCatalogVersion(version);
        categoryMappingRepository.save(mapping);
    }

    private ResultActions editCategory(Long categoryId, String name) throws Exception {
        var request = multipart("/api/admin/categories/" + categoryId);
        request.with(req -> {
            req.setMethod("PUT");
            return req;
        });
        return mockMvc.perform(request.header("Host", hostHeader(store)).header("Authorization", "Bearer " + token)
                .param("name", name).param("active", "true").param("sortOrder", "0").param("isFeatured", "false"));
    }

    private PosCatalogCommand categoryCommand(Long categoryId) {
        return commandRepository.findAll().stream()
                .filter(c -> c.getCategory() != null && c.getCategory().getId().equals(categoryId))
                .filter(c -> c.getStatus() == PosCatalogCommand.Status.PENDING)
                .findFirst().orElseThrow();
    }

    private ResultActions adjust(String json) throws Exception {
        return mockMvc.perform(post("/api/admin/products/" + product.getId() + "/pos-stock-adjustments")
                .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions ownershipOf(Product p) throws Exception {
        return mockMvc.perform(get("/api/admin/products/" + p.getId() + "/pos-ownership")
                .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token));
    }

    private Map<String, Object> state(long version, String name, String sku, long price) {
        return state(version, name, sku, price, 10);
    }

    private void flushClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private Map<String, Object> state(long version, String name, String sku, long price, long stockWeb) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("product_id", EXTERNAL_ID);
        state.put("version", version);
        state.put("sku", sku);
        state.put("barcode", null);
        state.put("name", name);
        state.put("price", price);
        state.put("tax_exempt", false);
        state.put("kind", "PRODUCT");
        state.put("stock_web", stockWeb);
        state.put("category_id", null);
        state.put("active", true);
        state.put("published", true);
        return state;
    }

    private static PosCommandResponse applied(Map<String, Object> state) {
        return new PosCommandResponse(PosCommandResponse.Outcome.APPLIED, 200, null, null,
                Map.of("command_id", "x", "duplicate", false, "state", state), null, null);
    }

    private static PosCommandResponse conflict(Map<String, Object> current) {
        return new PosCommandResponse(PosCommandResponse.Outcome.CONFLICT, 409, "VERSION_CONFLICT",
                "El producto cambió en el POS", null, Map.of("current", current), null);
    }

    private PosCatalogCommand onlyCommand() {
        List<PosCatalogCommand> commands = commandsOfProduct();
        assertThat(commands).hasSize(1);
        return commands.getFirst();
    }

    private PosCatalogCommand pending() {
        return commandsOfProduct().stream().filter(c -> c.getStatus() == PosCatalogCommand.Status.PENDING)
                .findFirst().orElseThrow();
    }

    private List<PosCatalogCommand> commandsOfProduct() {
        return commandRepository.findAll().stream().filter(c -> c.getProduct() != null && c.getProduct().getId().equals(product.getId()))
                .toList();
    }

    private OutboxMessage outboxOf(PosCatalogCommand command) {
        return outboxRepository.findByStoreIdAndDedupKey(store.getId(), "poscmd:" + command.getCommandId())
                .orElseThrow();
    }

    private ProductSyncMapping mapping() {
        return mappingRepository.findByExternalIdAndCompanyId(EXTERNAL_ID, connection.getCompanyId()).orElseThrow();
    }

    private Map<String, String> formFields() {
        Product p = productRepository.findById(product.getId()).orElseThrow();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("productType", "simple");
        fields.put("name", p.getName());
        fields.put("shortDescription", "");
        fields.put("description", "");
        fields.put("categoryId", String.valueOf(category.getId()));
        fields.put("active", "true");
        fields.put("isFeatured", "false");
        fields.put("isNew", "false");
        fields.put("sortOrder", "0");
        fields.put("isOnSale", "false");
        fields.put("sku", p.getSku());
        fields.put("price", p.getPrice().toPlainString());
        return fields;
    }

    private ResultActions update(String bearer, Map<String, String> fields) throws Exception {
        var request = multipart("/api/admin/products/" + product.getId());
        request.with(req -> {
            req.setMethod("PUT");
            return req;
        });
        fields.forEach(request::param);
        return mockMvc.perform(request.header("Host", hostHeader(store)).header("Authorization", "Bearer " + bearer));
    }

    private ResultActions ownership(String bearer) throws Exception {
        return mockMvc.perform(get("/api/admin/products/" + product.getId() + "/pos-ownership")
                .header("Host", hostHeader(store)).header("Authorization", "Bearer " + bearer));
    }
}
