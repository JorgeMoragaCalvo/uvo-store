package org.uvo.uvostore.pos;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.order.OrderPosCreditNote;
import org.uvo.uvostore.entity.order.OrderPosDocument;
import org.uvo.uvostore.entity.order.enums.FulfillmentStatus;
import org.uvo.uvostore.entity.order.enums.OrderStatus;
import org.uvo.uvostore.entity.order.enums.PaymentMethodType;
import org.uvo.uvostore.entity.order.enums.PaymentStatus;
import org.uvo.uvostore.entity.order.enums.PosDocumentStatus;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxStatus;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.SyncWebhookLog;
import org.uvo.uvostore.entity.pos.enums.WebhookStatus;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.repository.OrderPosCreditNoteRepository;
import org.uvo.uvostore.repository.OrderPosDocumentPdfRepository;
import org.uvo.uvostore.repository.OrderPosDocumentRepository;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.repository.PosConnectionKeyRepository;
import org.uvo.uvostore.repository.PosConnectionRepository;
import org.uvo.uvostore.repository.SyncWebHookLogRepository;
import org.uvo.uvostore.security.UvoHmac;
import org.uvo.uvostore.service.outbox.OutboxResult;
import org.uvo.uvostore.service.outbox.OutboxService;
import org.uvo.uvostore.service.outbox.PosSaleDocumentPdfHandler;
import org.uvo.uvostore.service.pos.PosClient;
import org.uvo.uvostore.service.pos.PosDocumentFetch;
import org.uvo.uvostore.service.pos.PosIntegrationPolicy;
import org.uvo.uvostore.service.pos.PosSaleDocumentPdfStore;
import org.uvo.uvostore.service.pos.PosOrderPayloadMapper;
import org.uvo.uvostore.support.IntegrationTestSupport;
import org.uvo.uvostore.support.PosSigning;
import org.uvo.uvostore.support.WithPosIntegration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S12, contrato v2 §8.3. El aviso {@code sale.document}: AlfozAPI le dice a la tienda qué documento emitió por una
 * venta web (999, 39 o 41), y la tienda lo guarda en la orden y lo muestra en el panel y en el seguimiento.
 */
@WithPosIntegration
class PosSaleDocumentTest extends IntegrationTestSupport {

    private static final String PATH = "/api/webhooks/pos/sale-document";

    @Autowired
    private OrderPosCreditNoteRepository creditNoteRepository;
    @Autowired
    private PosConnectionRepository connectionRepository;
    @Autowired
    private PosConnectionKeyRepository keyRepository;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private OutboxMessageRepository outboxRepository;
    @Autowired
    private OrderPosDocumentRepository documentRepository;
    @Autowired
    private SyncWebHookLogRepository logRepository;
    @Autowired
    private OrderPosDocumentPdfRepository pdfRepository;
    @Autowired
    private PosSaleDocumentPdfStore pdfStore;
    @Autowired
    private PosIntegrationPolicy posPolicy;
    @Autowired
    private org.uvo.uvostore.service.pos.PosCreditNotePdfStore creditNotePdfStore;

    private Store store;
    private PosConnection connection;
    private Order order;
    private String key;

    @BeforeEach
    void setUp() {
        store = createStore("boleta");
        connection = connection(store);
        order = order(store);
        key = sentToPos(order, connection.getCompanyId());
    }

    @Test
    @DisplayName("Un 999 emitido queda en la orden, con contrato 2 y la firma de la llave POS→tienda")
    void anIssued999IsStored() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":999,"folio":4521,"estado":"EMITIDO","estado_sii":"NO_APLICA",\
                        "emitido_at":"2026-12-15T12:00:39-03:00"}""")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.ignored").value(false));

        OrderPosDocument doc = onlyDocument();
        assertThat(doc.getCompanyId()).isEqualTo(connection.getCompanyId());
        assertThat(doc.getSaleId()).isEqualTo(90311L);
        assertThat(doc.getDocType()).isEqualTo((short) 999);
        assertThat(doc.getFolio()).isEqualTo(4521L);
        assertThat(doc.getStatus()).isEqualTo(PosDocumentStatus.EMITIDO);
        assertThat(doc.getSiiStatus()).isEqualTo("NO_APLICA");
        assertThat(doc.getIssuedAt()).isEqualTo(Instant.parse("2026-12-15T15:00:39Z"));
        assertThat(lastLog().getStatus()).isEqualTo(WebhookStatus.SUCCESS);
        assertThat(lastLog().getEventType()).isEqualTo("sale.document");
    }

    @Test
    @DisplayName("Un DTE pendiente y luego emitido: el aviso más nuevo reemplaza al anterior")
    void aPendingDteIsReplacedWhenIssued() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":null,"tipo_previsto":39,"estado":"PENDIENTE"}""")))
                .andExpect(status().isOk());
        OrderPosDocument pending = onlyDocument();
        assertThat(pending.getDocType()).isNull();
        assertThat(pending.getExpectedType()).isEqualTo((short) 39);
        assertThat(pending.getStatus()).isEqualTo(PosDocumentStatus.PENDIENTE);

        mockMvc.perform(signed(connection, notice(key, 2, """
                        {"tipo":39,"folio":128734,"estado":"EMITIDO","estado_sii":"ACEPTADO",\
                        "emitido_at":"2026-12-15T12:00:39-03:00"}""")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ignored").value(false));

        OrderPosDocument issued = onlyDocument();
        assertThat(issued.getDocType()).isEqualTo((short) 39);
        assertThat(issued.getExpectedType()).isNull();
        assertThat(issued.getFolio()).isEqualTo(128734L);
        assertThat(issued.getDocumentVersion()).isEqualTo(2);
    }

    @Test
    @DisplayName("Un aviso con una versión igual o más vieja se descarta con 200 ignored y no pisa el documento")
    void anOlderVersionIsIgnored() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 3, """
                        {"tipo":39,"folio":128734,"estado":"EMITIDO","estado_sii":"ACEPTADO"}""")))
                .andExpect(status().isOk());

        mockMvc.perform(signed(connection, notice(key, 2, """
                        {"tipo":null,"tipo_previsto":39,"estado":"PENDIENTE"}""")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ignored").value(true));
        mockMvc.perform(signed(connection, notice(key, 3, """
                        {"tipo":null,"tipo_previsto":39,"estado":"PENDIENTE"}""")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ignored").value(true));

        OrderPosDocument doc = onlyDocument();
        assertThat(doc.getStatus()).isEqualTo(PosDocumentStatus.EMITIDO);
        assertThat(doc.getDocumentVersion()).isEqualTo(3);
        assertThat(lastLog().getStatus()).isEqualTo(WebhookStatus.DISCARDED);
    }

    @Test
    @DisplayName("Un error de emisión se ve en el panel con su motivo, y en el seguimiento solo como pendiente")
    void anErrorIsShownToTheAdminOnly() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":null,"tipo_previsto":41,"estado":"ERROR","error":"Sin folios CAF de tipo 41"}""")))
                .andExpect(status().isOk());

        User admin = createAdmin(store, "boleta");
        String token = loginAdmin(store, admin);
        mockMvc.perform(get("/api/admin/orders/" + order.getId())
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.posDocuments[0].status").value("ERROR"))
                .andExpect(jsonPath("$.posDocuments[0].expectedType").value(41))
                .andExpect(jsonPath("$.posDocuments[0].errorMessage").value("Sin folios CAF de tipo 41"))
                .andExpect(jsonPath("$.posDocuments[0].companyId").value(connection.getCompanyId()));

        mockMvc.perform(get("/api/v1/orders/track").param("order_number", order.getOrderNumber())
                        .header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[0].status").value("PENDIENTE"))
                .andExpect(jsonPath("$.documents[0].folio").value(nullValue()))
                .andExpect(jsonPath("$.documents[0].errorMessage").doesNotExist())
                .andExpect(jsonPath("$.documents[0].companyId").doesNotExist());
    }

    @Test
    @DisplayName("El seguimiento muestra tipo y folio de una boleta emitida")
    void trackingShowsTheIssuedDocument() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":39,"folio":128734,"estado":"EMITIDO","estado_sii":"ACEPTADO",\
                        "emitido_at":"2026-12-15T12:00:39-03:00"}""")))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/orders/track").param("order_number", order.getOrderNumber())
                        .header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[0].type").value(39))
                .andExpect(jsonPath("$.documents[0].folio").value(128734))
                .andExpect(jsonPath("$.documents[0].status").value("EMITIDO"));
    }

    @Test
    @DisplayName("Una venta que la tienda no mandó a esta empresa es 404 y no escribe nada")
    void anUnknownSaleIs404() throws Exception {
        String unknown = PosOrderPayloadMapper.idempotencyKey("NO-EXISTE", connection.getCompanyId());

        mockMvc.perform(signed(connection, notice(unknown, 1, """
                        {"tipo":999,"folio":1,"estado":"EMITIDO"}""")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        assertThat(documentRepository.findByOrderIdOrderByCompanyIdAsc(order.getId())).isEmpty();
        assertThat(lastLog().getStatus()).isEqualTo(WebhookStatus.FAILED);
    }

    @Test
    @DisplayName("Otra empresa no puede colgarle un documento a una venta que no le hizo la tienda")
    void anotherCompanyCannotClaimTheSale() throws Exception {
        PosConnection other = connection(store);

        // La clave de la venta a la primera empresa, firmada por la segunda.
        mockMvc.perform(signed(other, notice(key, 1, """
                        {"tipo":999,"folio":1,"estado":"EMITIDO"}""")))
                .andExpect(status().isNotFound());

        assertThat(documentRepository.findByOrderIdOrderByCompanyIdAsc(order.getId())).isEmpty();
    }

    @Test
    @DisplayName("Una empresa conectada a otra tienda no alcanza las ventas de esta")
    void aConnectionOfAnotherStoreCannotReachTheSale() throws Exception {
        PosConnection foreign = connection(createStore("boleta-otra"));
        // Misma clave que tendría si la venta fuera suya: lo que la ata es la tienda de la conexión.
        String sameShape = PosOrderPayloadMapper.idempotencyKey(order.getOrderNumber(), foreign.getCompanyId());

        mockMvc.perform(signed(foreign, notice(sameShape, 1, """
                        {"tipo":999,"folio":1,"estado":"EMITIDO"}""")))
                .andExpect(status().isNotFound());

        assertThat(documentRepository.findByOrderIdOrderByCompanyIdAsc(order.getId())).isEmpty();
    }

    @Test
    @DisplayName("Un documento mal formado es 400 VALIDATION y queda en el registro como fallido")
    void anInvalidDocumentIs400() throws Exception {
        for (String document : List.of(
                "{\"tipo\":33,\"folio\":1,\"estado\":\"EMITIDO\"}",
                "{\"tipo\":39,\"estado\":\"EMITIDO\"}",
                "{\"tipo\":null,\"tipo_previsto\":999,\"estado\":\"PENDIENTE\"}",
                "{\"tipo\":39,\"folio\":1,\"estado\":\"RARO\"}",
                "{\"tipo\":39,\"folio\":0,\"estado\":\"EMITIDO\"}",
                "{\"tipo\":39,\"estado\":\"ANULADO\"}",
                "{\"tipo\":null,\"estado\":\"ANULADO\"}")) {
            mockMvc.perform(signed(connection, notice(key, 1, document)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION"));
            assertThat(lastLog().getStatus()).isEqualTo(WebhookStatus.FAILED);
        }
        assertThat(documentRepository.findByOrderIdOrderByCompanyIdAsc(order.getId())).isEmpty();
    }

    @Test
    @DisplayName("Una orden vendida a dos empresas guarda un documento por cada una")
    void oneDocumentPerCompany() throws Exception {
        PosConnection second = connection(store);
        String secondKey = sentToPos(order, second.getCompanyId());

        mockMvc.perform(signed(connection, notice(key, 1, "{\"tipo\":999,\"folio\":10,\"estado\":\"EMITIDO\"}")))
                .andExpect(status().isOk());
        mockMvc.perform(signed(second, notice(secondKey, 1, "{\"tipo\":999,\"folio\":20,\"estado\":\"EMITIDO\"}")))
                .andExpect(status().isOk());

        List<OrderPosDocument> docs = documentRepository.findByOrderIdOrderByCompanyIdAsc(order.getId());
        assertThat(docs).extracting(OrderPosDocument::getFolio).containsExactly(10L, 20L);
    }

    @Test
    @DisplayName("El contrato 2 solo se acepta en esta ruta: un aviso v1 con contrato 2 sigue siendo 400")
    void contractTwoOnlyHere() throws Exception {
        mockMvc.perform(PosSigning.signedPost("/api/webhooks/pos/stock-updated", "{}",
                        String.valueOf(connection.getCompanyId()), PosSigning.inboundKeyId(connection),
                        PosSigning.inboundSecret(connection), now(), UvoHmac.newNonce(), "2"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_CONTRACT"));
        mockMvc.perform(PosSigning.signedPost(PATH, notice(key, 1, "{\"tipo\":999,\"folio\":1,\"estado\":\"EMITIDO\"}"),
                        String.valueOf(connection.getCompanyId()), PosSigning.inboundKeyId(connection),
                        PosSigning.inboundSecret(connection), now(), UvoHmac.newNonce(), "3"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_CONTRACT"));
    }

    @Test
    @DisplayName("Sin firma no se atiende")
    void unsignedIs401() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(PATH)
                        .header(UvoHmac.HEADER_CONTRACT, "2").contentType("application/json")
                        .content(notice(key, 1, "{\"tipo\":999,\"folio\":1,\"estado\":\"EMITIDO\"}")))
                .andExpect(status().isUnauthorized());
        assertThat(documentRepository.findByOrderIdOrderByCompanyIdAsc(order.getId())).isEmpty();
    }

    // ------------------------------------------------------------------------------ §6.7: el PDF del documento

    private static final byte[] PDF = "%PDF-1.4\n% boleta de prueba\n%%EOF".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    @Test
    @DisplayName("PDF: un documento emitido encola la descarga; el handler lo trae por v2 y el panel lo sirve")
    void anIssuedDocumentBringsItsPdf() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":999,"folio":4521,"estado":"EMITIDO","estado_sii":"NO_APLICA"}""")))
                .andExpect(status().isOk());

        OutboxMessage row = pdfRow(1);
        assertThat(row.getType()).isEqualTo(OutboxType.POS_DOCUMENT_PDF);
        assertThat(row.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(row.getCompanyId()).isEqualTo(connection.getCompanyId());

        PosClient client = mock(PosClient.class);
        when(client.fetchSaleDocument(any(), eq(key))).thenReturn(PosDocumentFetch.ok(PDF));
        assertThat(handler(client).handle(row).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);

        Long documentId = onlyDocument().getId();
        assertThat(pdfRepository.findById(documentId)).get()
                .satisfies(pdf -> {
                    assertThat(pdf.getContent()).isEqualTo(PDF);
                    assertThat(pdf.getDocumentVersion()).isEqualTo(1);
                    assertThat(pdf.getSizeBytes()).isEqualTo(PDF.length);
                });

        String token = loginAdmin(store, createAdmin(store, "pdf"));
        mockMvc.perform(get("/api/admin/orders/" + order.getId())
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.posDocuments[0].id").value(documentId))
                .andExpect(jsonPath("$.posDocuments[0].pdfAvailable").value(true));
        mockMvc.perform(get("/api/admin/orders/" + order.getId() + "/pos-documents/" + documentId + "/pdf")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.startsWith("attachment; filename=\"documento-999-4521-")))
                .andExpect(content().bytes(PDF));

        // El seguimiento público no ofrece el PDF: busca la orden solo por su número.
        mockMvc.perform(get("/api/v1/orders/track").param("order_number", order.getOrderNumber())
                        .header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[0].pdfAvailable").doesNotExist());
    }

    @Test
    @DisplayName("PDF: un DTE pendiente o con error no encola nada")
    void aPendingDocumentHasNoPdf() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":null,"tipo_previsto":39,"estado":"PENDIENTE"}""")))
                .andExpect(status().isOk());
        mockMvc.perform(signed(connection, notice(key, 2, """
                        {"tipo":null,"tipo_previsto":39,"estado":"ERROR","error":"Sin folios"}""")))
                .andExpect(status().isOk());

        assertThat(outboxRepository.findAll()).noneMatch(m -> m.getType() == OutboxType.POS_DOCUMENT_PDF
                && m.getOrder() != null && m.getOrder().getId().equals(order.getId()));
    }

    @Test
    @DisplayName("Un DTE cancelado antes de emitirse (reversa total, v2 §9) queda ANULADO sin folio y sin PDF")
    void aDteCancelledBeforeIssuingHasNoPdf() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":null,"tipo_previsto":39,"estado":"PENDIENTE"}""")))
                .andExpect(status().isOk());
        mockMvc.perform(signed(connection, notice(key, 2, """
                        {"tipo":null,"tipo_previsto":39,"estado":"ANULADO"}""")))
                .andExpect(status().isOk());

        OrderPosDocument document = onlyDocument();
        assertThat(document.getStatus().name()).isEqualTo("ANULADO");
        assertThat(document.getFolio()).isNull();
        assertThat(outboxRepository.findAll()).noneMatch(m -> m.getType() == OutboxType.POS_DOCUMENT_PDF
                && m.getOrder() != null && m.getOrder().getId().equals(order.getId()));
    }

    @Test
    @DisplayName("PDF: 409 sin emitir y la red se reintentan; 404 o un rechazo quedan definitivos")
    void fetchOutcomes() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":39,"folio":77,"estado":"EMITIDO","estado_sii":"ACEPTADO"}""")))
                .andExpect(status().isOk());
        OutboxMessage row = pdfRow(1);
        PosClient client = mock(PosClient.class);

        when(client.fetchSaleDocument(any(), eq(key))).thenReturn(
                PosDocumentFetch.of(PosDocumentFetch.Status.NOT_ISSUED, "409"));
        assertThat(handler(client).handle(row).outcome()).isEqualTo(OutboxResult.Outcome.RETRYABLE);
        when(client.fetchSaleDocument(any(), eq(key))).thenReturn(PosDocumentFetch.retryable("timeout", null));
        assertThat(handler(client).handle(row).outcome()).isEqualTo(OutboxResult.Outcome.RETRYABLE);
        when(client.fetchSaleDocument(any(), eq(key))).thenReturn(
                PosDocumentFetch.of(PosDocumentFetch.Status.NOT_FOUND, "404"));
        assertThat(handler(client).handle(row).outcome()).isEqualTo(OutboxResult.Outcome.PERMANENT);
        when(client.fetchSaleDocument(any(), eq(key))).thenReturn(
                PosDocumentFetch.of(PosDocumentFetch.Status.REJECTED, "no es un PDF"));
        assertThat(handler(client).handle(row).outcome()).isEqualTo(OutboxResult.Outcome.PERMANENT);
        // Una huérfana en vuelo no queda incierta: pedir un PDF otra vez no tiene efectos.
        assertThat(handler(client).resolveUncertain(row, "murió").outcome())
                .isEqualTo(OutboxResult.Outcome.RETRYABLE);
        assertThat(pdfRepository.findById(onlyDocument().getId())).isEmpty();
    }

    @Test
    @DisplayName("PDF: la descarga de una versión reemplazada se omite sin llamar al POS; la nueva trae el suyo")
    void aSupersededVersionIsSkipped() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":39,"folio":77,"estado":"EMITIDO","estado_sii":"ACEPTADO"}""")))
                .andExpect(status().isOk());
        mockMvc.perform(signed(connection, notice(key, 2, """
                        {"tipo":39,"folio":77,"estado":"ANULADO","estado_sii":"ACEPTADO"}""")))
                .andExpect(status().isOk());
        PosClient client = mock(PosClient.class);
        when(client.fetchSaleDocument(any(), eq(key))).thenReturn(PosDocumentFetch.ok(PDF));

        assertThat(handler(client).handle(pdfRow(1)).outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
        verify(client, never()).fetchSaleDocument(any(), any());

        assertThat(handler(client).handle(pdfRow(2)).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        assertThat(pdfRepository.findVersionByDocumentId(onlyDocument().getId())).contains(2);
        // Ya guardado: otra entrega de la misma versión no vuelve a pedirlo.
        assertThat(handler(client).handle(pdfRow(2)).outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
    }

    @Test
    @DisplayName("PDF: otra tienda, otra orden o un documento sin PDF son 404")
    void thePdfStaysInItsStore() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":999,"folio":4521,"estado":"EMITIDO","estado_sii":"NO_APLICA"}""")))
                .andExpect(status().isOk());
        Long documentId = onlyDocument().getId();
        String token = loginAdmin(store, createAdmin(store, "pdf404"));
        // Sin PDF todavía.
        mockMvc.perform(get("/api/admin/orders/" + order.getId() + "/pos-documents/" + documentId + "/pdf")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());

        PosClient client = mock(PosClient.class);
        when(client.fetchSaleDocument(any(), eq(key))).thenReturn(PosDocumentFetch.ok(PDF));
        handler(client).handle(pdfRow(1));

        Order other = order(store);
        mockMvc.perform(get("/api/admin/orders/" + other.getId() + "/pos-documents/" + documentId + "/pdf")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());

        Store foreign = createStore("boleta-ajena");
        String foreignToken = loginAdmin(foreign, createAdmin(foreign, "ajeno"));
        mockMvc.perform(get("/api/admin/orders/" + order.getId() + "/pos-documents/" + documentId + "/pdf")
                        .header("Host", hostHeader(foreign)).header("Authorization", "Bearer " + foreignToken))
                .andExpect(status().isNotFound());
    }

    @Autowired
    private org.uvo.uvostore.service.outbox.SaleDocumentEmailComposer emailComposer;
    @Autowired
    private org.uvo.uvostore.repository.StoreMailSettingsRepository mailSettingsRepository;

    @Test
    @DisplayName("Punto abierto 5: la boleta emitida se encola una vez para el comprador, y sale con el PDF por el correo de la tienda")
    void anIssuedDocumentIsEmailedToTheBuyer() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 1, """
                        {"tipo":null,"tipo_previsto":39,"estado":"PENDIENTE"}""")))
                .andExpect(status().isOk());
        String dedupKey = OutboxService.saleDocumentEmailDedupKey(order.getId(), connection.getCompanyId(), 777L);
        assertThat(outboxRepository.findByStoreIdAndDedupKey(store.getId(), dedupKey)).isEmpty();

        mockMvc.perform(signed(connection, notice(key, 2, """
                        {"tipo":39,"folio":777,"estado":"EMITIDO","estado_sii":"ENVIADO"}""")))
                .andExpect(status().isOk());
        // El aviso siguiente repite el estado: no se encola otra vez.
        mockMvc.perform(signed(connection, notice(key, 3, """
                        {"tipo":39,"folio":777,"estado":"EMITIDO","estado_sii":"ACEPTADO"}""")))
                .andExpect(status().isOk());
        OutboxMessage row = outboxRepository.findByStoreIdAndDedupKey(store.getId(), dedupKey).orElseThrow();
        assertThat(row.getType()).isEqualTo(OutboxType.SALE_DOCUMENT_EMAIL);
        assertThat(outboxRepository.findAll().stream()
                .filter(m -> m.getType() == OutboxType.SALE_DOCUMENT_EMAIL
                        && m.getStore().getId().equals(store.getId())).count()).isEqualTo(1);

        // Sin servicio de correo la tienda no lo envía.
        Long companyId = connection.getCompanyId();
        assertThat(emailComposer.compose(order.getId(), companyId, 777L).skipReason())
                .isEqualTo(org.uvo.uvostore.service.mail.StoreMailer.NOT_CONFIGURED);

        org.uvo.uvostore.entity.mail.StoreMailSettings settings =
                org.uvo.uvostore.entity.mail.StoreMailSettings.empty(store.getId());
        settings.setMode(org.uvo.uvostore.entity.mail.enums.StoreMailMode.OWN_SMTP);
        settings.setSmtpHost("8.8.8.8");
        settings.setSmtpPort(587);
        settings.setSmtpSecurity(org.uvo.uvostore.entity.mail.enums.SmtpSecurity.STARTTLS);
        settings.setFromEmail("ventas@tienda.cl");
        mailSettingsRepository.saveAndFlush(settings);

        // Con servicio, espera el PDF: armarlo falla, y el despachador lo reintenta.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> emailComposer.compose(order.getId(), companyId, 777L))
                .isInstanceOf(IllegalStateException.class);

        pdfStore.save(onlyDocument().getId(), 3, PDF);
        org.uvo.uvostore.service.outbox.EmailDraft draft = emailComposer.compose(order.getId(), companyId, 777L);
        assertThat(draft.skipped()).isFalse();
        assertThat(draft.to()).isEqualTo(order.getCustomerEmail());
        assertThat(draft.subject()).isEqualTo("Boleta electrónica N° 777 de tu compra " + order.getOrderNumber());
        assertThat(draft.attachmentName()).isEqualTo("boleta-777.pdf");
        assertThat(draft.attachmentContent()).isEqualTo(PDF);

        org.uvo.uvostore.service.mail.StoreMailer mailer = mock(org.uvo.uvostore.service.mail.StoreMailer.class);
        when(mailer.deliver(any(), any())).thenReturn(org.uvo.uvostore.service.mail.StoreMailer.Result.sent());
        org.uvo.uvostore.service.outbox.SaleDocumentEmailHandler emailHandler =
                new org.uvo.uvostore.service.outbox.SaleDocumentEmailHandler(emailComposer, mailer);
        assertThat(emailHandler.handle(row).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        org.mockito.Mockito.verify(mailer).deliver(eq(store.getId()),
                org.mockito.ArgumentMatchers.argThat(d -> "boleta-777.pdf".equals(d.attachmentName())));

        // La tienda puede no mandarla.
        settings = mailSettingsRepository.findById(store.getId()).orElseThrow();
        settings.setSendSaleDocument(false);
        mailSettingsRepository.saveAndFlush(settings);
        assertThat(emailComposer.compose(order.getId(), companyId, 777L).skipReason())
                .contains("no envía la boleta");
        settings.setSendSaleDocument(true);
        mailSettingsRepository.saveAndFlush(settings);

        // Anulada antes de salir, ya no se envía.
        mockMvc.perform(signed(connection, notice(key, 4, """
                        {"tipo":39,"folio":777,"estado":"ANULADO","estado_sii":"ACEPTADO"}""")))
                .andExpect(status().isOk());
        assertThat(emailComposer.compose(order.getId(), companyId, 777L).skipReason()).contains("ya no está emitido");
    }

    private PosSaleDocumentPdfHandler handler(PosClient client) {
        return new PosSaleDocumentPdfHandler(client, pdfStore, connectionRepository, posPolicy);
    }

    private OutboxMessage pdfRow(int version) {
        return outboxRepository.findByStoreIdAndDedupKey(store.getId(),
                OutboxService.saleDocumentPdfDedupKey(order.getId(), connection.getCompanyId(), version)).orElseThrow();
    }

    // ------------------------------------------------------------------------------------------------------------

    private OrderPosDocument onlyDocument() {
        List<OrderPosDocument> docs = documentRepository.findByOrderIdOrderByCompanyIdAsc(order.getId());
        assertThat(docs).hasSize(1);
        return docs.get(0);
    }

    private SyncWebhookLog lastLog() {
        return logRepository.findAll().stream()
                .filter(l -> l.getCompanyId().equals(connection.getCompanyId()))
                .max(Comparator.comparing(SyncWebhookLog::getId))
                .orElseThrow();
    }

    @Test
    @DisplayName("Las notas de crédito del aviso quedan en el documento, en el panel y en el seguimiento sin el motivo")
    void creditNotesAreStoredAndShown() throws Exception {
        mockMvc.perform(signed(connection, notice(key, 2, """
                        {"tipo":39,"folio":128734,"estado":"EMITIDO","estado_sii":"ACEPTADO",\
                        "emitido_at":"2026-12-15T12:00:39-03:00"}""", """
                        [{"reversal_key":"%1$s:R1","tipo":61,"folio":5531,"estado":"EMITIDO","total":10000,\
                        "estado_sii":"ACEPTADO","emitido_at":"2026-12-16T10:00:00-03:00"},\
                        {"reversal_key":"%1$s:R2","tipo":61,"estado":"ERROR","total":3000,"error":"Sin folios"}]"""
                        .formatted(key))))
                .andExpect(status().isOk());

        String token = loginAdmin(store, createAdmin(store, "nc"));
        mockMvc.perform(get("/api/admin/orders/" + order.getId())
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.posDocuments[0].creditNotes.length()").value(2))
                .andExpect(jsonPath("$.posDocuments[0].creditNotes[0].reversalSeq").value(1))
                .andExpect(jsonPath("$.posDocuments[0].creditNotes[0].folio").value(5531))
                .andExpect(jsonPath("$.posDocuments[0].creditNotes[0].total").value(10000))
                .andExpect(jsonPath("$.posDocuments[0].creditNotes[1].status").value("ERROR"))
                .andExpect(jsonPath("$.posDocuments[0].creditNotes[1].errorMessage").value("Sin folios"));

        mockMvc.perform(get("/api/v1/orders/track").param("order_number", order.getOrderNumber())
                        .header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documents[0].creditNotes[0].folio").value(5531))
                .andExpect(jsonPath("$.documents[0].creditNotes[1].status").value("PENDIENTE"))
                .andExpect(jsonPath("$.documents[0].creditNotes[1].folio").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Sin folios"))));
    }

    @Test
    @DisplayName("PDF de la nota de crédito: una nota emitida se encola una vez por folio, se trae por v2 y el panel la sirve")
    void anIssuedCreditNoteBringsItsPdf() throws Exception {
        String document = """
                {"tipo":39,"folio":128734,"estado":"EMITIDO","estado_sii":"ACEPTADO"}""";
        mockMvc.perform(signed(connection, notice(key, 2, document, """
                        [{"reversal_key":"%s:R1","tipo":61,"estado":"PENDIENTE","total":10000}]""".formatted(key))))
                .andExpect(status().isOk());
        assertThat(outboxRepository.findAll()).noneMatch(m -> m.getType() == OutboxType.POS_CREDIT_NOTE_PDF
                && m.getStore().getId().equals(store.getId()));

        String issued = """
                [{"reversal_key":"%s:R1","tipo":61,"folio":5531,"estado":"EMITIDO","total":10000}]""".formatted(key);
        mockMvc.perform(signed(connection, notice(key, 3, document, issued))).andExpect(status().isOk());
        // El aviso siguiente repite la nota: no se encola otra vez, ni rompe el aviso.
        mockMvc.perform(signed(connection, notice(key, 4, document, issued))).andExpect(status().isOk());
        String dedup = OutboxService.creditNotePdfDedupKey(order.getId(), connection.getCompanyId(), 1, 5531);
        OutboxMessage row = outboxRepository.findByStoreIdAndDedupKey(store.getId(), dedup).orElseThrow();
        assertThat(row.getType()).isEqualTo(OutboxType.POS_CREDIT_NOTE_PDF);
        assertThat(outboxRepository.findAll()).filteredOn(m -> m.getType() == OutboxType.POS_CREDIT_NOTE_PDF
                && m.getStore().getId().equals(store.getId())).hasSize(1);

        PosClient client = mock(PosClient.class);
        when(client.fetchCreditNoteDocument(any(), eq(key), eq(key + ":R1"))).thenReturn(PosDocumentFetch.ok(PDF));
        org.uvo.uvostore.service.outbox.PosCreditNotePdfHandler noteHandler =
                new org.uvo.uvostore.service.outbox.PosCreditNotePdfHandler(client, creditNotePdfStore,
                        connectionRepository, posPolicy);
        assertThat(noteHandler.handle(row).outcome()).isEqualTo(OutboxResult.Outcome.DELIVERED);
        // Ya guardado: otra entrega de la misma fila no vuelve a llamar al POS.
        assertThat(noteHandler.handle(row).outcome()).isEqualTo(OutboxResult.Outcome.SKIPPED);
        verify(client, org.mockito.Mockito.times(1)).fetchCreditNoteDocument(any(), any(), any());

        Long documentId = onlyDocument().getId();
        String token = loginAdmin(store, createAdmin(store, "ncpdf"));
        mockMvc.perform(get("/api/admin/orders/" + order.getId())
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.posDocuments[0].creditNotes[0].pdfAvailable").value(true));
        mockMvc.perform(get("/api/admin/orders/" + order.getId() + "/pos-documents/" + documentId
                                + "/credit-notes/1/pdf")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.startsWith("attachment; filename=\"nota-credito-61-5531-")))
                .andExpect(content().bytes(PDF));
        mockMvc.perform(get("/api/admin/orders/" + order.getId() + "/pos-documents/" + documentId
                                + "/credit-notes/2/pdf")
                        .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());

        // Otra tienda no alcanza el PDF aunque nombre la orden y el documento.
        Store foreign = createStore("ajena-nc");
        String foreignToken = loginAdmin(foreign, createAdmin(foreign, "ajena-nc"));
        mockMvc.perform(get("/api/admin/orders/" + order.getId() + "/pos-documents/" + documentId
                                + "/credit-notes/1/pdf")
                        .header("Host", hostHeader(foreign)).header("Authorization", "Bearer " + foreignToken))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Un aviso más nuevo reemplaza la lista de notas; uno viejo no la toca")
    void aNewerNoticeReplacesTheCreditNotes() throws Exception {
        String document = """
                {"tipo":39,"folio":128734,"estado":"EMITIDO","estado_sii":"ACEPTADO"}""";
        mockMvc.perform(signed(connection, notice(key, 2, document, """
                        [{"reversal_key":"%s:R1","tipo":61,"estado":"PENDIENTE","total":10000}]""".formatted(key))))
                .andExpect(status().isOk());
        mockMvc.perform(signed(connection, notice(key, 3, document, """
                        [{"reversal_key":"%s:R1","tipo":61,"folio":5531,"estado":"EMITIDO","total":10000}]"""
                        .formatted(key))))
                .andExpect(status().isOk());
        mockMvc.perform(signed(connection, notice(key, 1, document, "[]")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ignored").value(true));

        List<OrderPosCreditNote> notes = creditNoteRepository.findByDocumentIdInOrderByReversalSeqAsc(
                List.of(onlyDocument().getId()));
        assertThat(notes).singleElement().satisfies(n -> {
            assertThat(n.getStatus()).isEqualTo("EMITIDO");
            assertThat(n.getFolio()).isEqualTo(5531L);
            assertThat(n.getReversalSeq()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("Una nota de otra venta, con otro tipo o emitida sin folio es 400 y no se guarda nada")
    void invalidCreditNotesAre400() throws Exception {
        String document = """
                {"tipo":39,"folio":128734,"estado":"EMITIDO"}""";
        for (String notes : List.of(
                "[{\"reversal_key\":\"otra:1:R1\",\"tipo\":61,\"estado\":\"PENDIENTE\",\"total\":1}]",
                "[{\"reversal_key\":\"" + key + ":R1\",\"tipo\":33,\"estado\":\"PENDIENTE\",\"total\":1}]",
                "[{\"reversal_key\":\"" + key + ":R1\",\"tipo\":61,\"estado\":\"EMITIDO\",\"total\":1}]",
                "[{\"reversal_key\":\"" + key + ":R1\",\"tipo\":61,\"estado\":\"PENDIENTE\",\"total\":1},"
                        + "{\"reversal_key\":\"" + key + ":R1\",\"tipo\":61,\"estado\":\"PENDIENTE\",\"total\":1}]")) {
            mockMvc.perform(signed(connection, notice(key, 1, document, notes)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION"));
        }
        assertThat(documentRepository.findByOrderIdOrderByCompanyIdAsc(order.getId())).isEmpty();
    }

    private static String notice(String idempotencyKey, int version, String document, String creditNotes) {
        return """
                {"event":"sale.document","event_id":"1a7d3e9b-5c2f-4b8a-9e1d-6f4c0b2a8e57",\
                "occurred_at":"2026-12-15T12:00:41-03:00",\
                "data":{"idempotency_key":"%s","sale_id":90311,"document_version":%d,"document":%s,\
                "credit_notes":%s}}"""
                .formatted(idempotencyKey, version, document, creditNotes);
    }

    /** Como lo arma {@code EcommerceDespachador.documentoDeVenta} de AlfozAPI. */
    private static String notice(String idempotencyKey, int version, String document) {
        return """
                {"event":"sale.document","event_id":"1a7d3e9b-5c2f-4b8a-9e1d-6f4c0b2a8e57",\
                "occurred_at":"2026-12-15T12:00:41-03:00",\
                "data":{"idempotency_key":"%s","sale_id":90311,"document_version":%d,"document":%s}}"""
                .formatted(idempotencyKey, version, document);
    }

    private static org.springframework.test.web.servlet.RequestBuilder signed(PosConnection connection, String body) {
        return PosSigning.signedPost(PATH, body, String.valueOf(connection.getCompanyId()),
                PosSigning.inboundKeyId(connection), PosSigning.inboundSecret(connection), now(), UvoHmac.newNonce(),
                "2");
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }

    private PosConnection connection(Store store) {
        PosConnection c = new PosConnection();
        c.setStore(store);
        c.setCompanyName("Empresa POS");
        c.setCompanyId(nextSeq());
        c.setApiUrl("https://pos.test.local/api");
        c.setActive(true);
        return PosSigning.installKeys(keyRepository, connectionRepository.save(c));
    }

    private Order order(Store store) {
        Order o = new Order();
        o.setStore(store);
        o.setOrderNumber("UVO-BOLETA-" + nextSeq());
        o.setCustomerEmail("comprador@test.local");
        o.setCustomerFirstName("Test");
        o.setCustomerLastName("Comprador");
        o.setSubtotal(new BigDecimal("1000"));
        o.setDiscountAmount(BigDecimal.ZERO);
        o.setShippingCost(BigDecimal.ZERO);
        o.setTaxAmount(BigDecimal.ZERO);
        o.setTotal(new BigDecimal("1000"));
        o.setStatus(OrderStatus.PROCESSING);
        o.setPaymentStatus(PaymentStatus.PAID);
        o.setPaymentMethod(PaymentMethodType.WEBPAY);
        o.setFulfillmentStatus(FulfillmentStatus.UNFULFILLED);
        return orderRepository.save(o);
    }

    /** La fila POS_ORDER con que la tienda mandó la venta, como la escribe {@code OutboxService}. */
    private String sentToPos(Order order, Long companyId) {
        String idempotencyKey = PosOrderPayloadMapper.idempotencyKey(order.getOrderNumber(), companyId);
        outboxRepository.save(OutboxMessage.builder()
                .order(order)
                .store(order.getStore())
                .type(OutboxType.POS_ORDER)
                .companyId(companyId)
                .dedupKey(OutboxService.posOrderDedupKey(idempotencyKey))
                .status(OutboxStatus.SENT)
                .attempts(1)
                .nextAttemptAt(Instant.now())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build());
        return idempotencyKey;
    }
}
