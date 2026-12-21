package org.uvo.uvostore.service.pos;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.order.OrderPosCreditNote;
import org.uvo.uvostore.entity.order.OrderPosDocument;
import org.uvo.uvostore.entity.order.enums.PosDocumentStatus;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.pos.PosConnection;
import org.uvo.uvostore.entity.pos.SyncWebhookLog;
import org.uvo.uvostore.repository.OrderPosCreditNoteRepository;
import org.uvo.uvostore.repository.OrderPosDocumentRepository;
import org.uvo.uvostore.repository.OrderRepository;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.service.outbox.OutboxService;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * S12, contrato v2 §8.3. Guarda en la orden el documento que el POS emitió por su venta web: tipo (999, 39 o 41),
 * folio y estado. AlfozAPI lo avisa al nacer (un 999 nace con la venta; un DTE, {@code PENDIENTE}), al emitirse, al
 * fallar y al anularse, cada vez con un {@code document_version} mayor.
 *
 * <ul>
 *   <li><b>De qué orden es.</b> La clave de idempotencia es la que la tienda le dio a la venta
 *       ({@code <orden>:<empresa>}). Se busca la fila {@code POS_ORDER} del outbox con esa clave en la tienda de la
 *       conexión, y su empresa tiene que ser la de la llave: así una empresa no puede colgar un documento a una orden
 *       que no le vendió, ni a una de otra tienda. Sin esa fila, {@link Kind#UNKNOWN_SALE} (404, a revisión en
 *       AlfozAPI).</li>
 *   <li><b>Orden de los avisos.</b> Se aplica solo con una versión mayor que la guardada, en una sola sentencia
 *       ({@link OrderPosDocumentRepository#upsertIfNewer}); uno igual o menor es {@link Kind#IGNORED}, 200.</li>
 *   <li><b>Qué no se guarda.</b> Nada del comprador: el aviso no lo trae. El motivo de un {@code ERROR} se guarda
 *       para el panel y se recorta; el seguimiento público no lo muestra.</li>
 * </ul>
 *
 * <p>Las notas de crédito de las reversas de la venta (contrato v2 §9) vienen en el mismo aviso, siempre la lista
 * completa: cuando el aviso se aplica, reemplazan a las guardadas de ese documento (V47).
 *
 * <p>Un documento emitido o anulado encola además la descarga de su PDF (§6.7, {@code PosSaleDocumentPdfHandler}).
 * Fuera de alcance, y dicho para que no se suponga: el correo al comprador (punto abierto 5 del contrato).
 */
@Service
public class PosSaleDocumentService {

    static final String EVENT = "sale.document";
    static final int MAX_ERROR_LENGTH = 500;
    private static final Set<Integer> TYPES = Set.of(999, 39, 41);
    private static final Set<Integer> EXPECTED_TYPES = Set.of(39, 41);
    private static final Set<String> CREDIT_NOTE_STATUSES = Set.of("PENDIENTE", "EMITIDO", "ERROR");
    /** La clave de una reversa: la de la venta, {@code :R} y su número (contrato v2 §9). */
    private static final Pattern REVERSAL_KEY = Pattern.compile("^(.+):R([1-9][0-9]{0,4})$");

    public enum Kind { APPLIED, IGNORED, UNKNOWN_SALE, INVALID }

    public record Outcome(Kind kind, SyncWebhookLog log, String message) {
    }

    private final OutboxMessageRepository outboxRepository;
    private final OrderPosDocumentRepository documentRepository;
    private final PosInboundLog inboundLog;
    private final OutboxService outboxService;
    private final OrderRepository orderRepository;
    private final OrderPosCreditNoteRepository creditNoteRepository;
    private final PosCreditNotePdfStore creditNotePdfStore;

    public PosSaleDocumentService(OutboxMessageRepository outboxRepository,
                                  OrderPosDocumentRepository documentRepository, PosInboundLog inboundLog,
                                  OutboxService outboxService, OrderRepository orderRepository,
                                  OrderPosCreditNoteRepository creditNoteRepository,
                                  PosCreditNotePdfStore creditNotePdfStore) {
        this.creditNotePdfStore = creditNotePdfStore;
        this.outboxRepository = outboxRepository;
        this.documentRepository = documentRepository;
        this.inboundLog = inboundLog;
        this.outboxService = outboxService;
        this.orderRepository = orderRepository;
        this.creditNoteRepository = creditNoteRepository;
    }

    @Transactional
    public Outcome apply(PosConnection connection, SaleDocumentPayload payload) {
        SyncWebhookLog log = inboundLog.open(payload.companyId(), EVENT, logPayload(payload));

        Optional<String> invalid = validate(payload);
        if (invalid.isPresent()) {
            return new Outcome(Kind.INVALID, inboundLog.failed(log, invalid.get()), invalid.get());
        }

        Optional<OutboxMessage> sale = outboxRepository
                .findByStoreIdAndDedupKey(connection.getStore().getId(),
                        OutboxService.posOrderDedupKey(payload.idempotencyKey()))
                .filter(m -> m.getType() == OutboxType.POS_ORDER && m.getOrder() != null)
                .filter(m -> Objects.equals(m.getCompanyId(), payload.companyId()));
        if (sale.isEmpty()) {
            String message = "La tienda no tiene una venta con esa clave para esta empresa";
            return new Outcome(Kind.UNKNOWN_SALE, inboundLog.failed(log, message), message);
        }

        Long orderId = sale.get().getOrder().getId();
        int applied = documentRepository.upsertIfNewer(orderId, payload.companyId(),
                payload.saleId(), payload.documentVersion(), shortOrNull(payload.type()),
                payload.type() == null ? shortOrNull(payload.expectedType()) : null, payload.folio(),
                payload.status(), trimToNull(payload.siiStatus(), 40),
                payload.issuedAt() == null ? null : payload.issuedAt().toInstant(),
                PosDocumentStatus.ERROR.name().equals(payload.status())
                        ? trimToNull(payload.error(), MAX_ERROR_LENGTH) : null);
        if (applied == 0) {
            return new Outcome(Kind.IGNORED, inboundLog.discarded(log,
                    "document_version " + payload.documentVersion() + " ya aplicada o más vieja"), null);
        }
        Long documentId = replaceCreditNotes(orderId, payload);
        for (SaleDocumentPayload.CreditNote n : payload.creditNotes()) {
            // §9: el PDF de cada nota emitida se trae después, por el outbox, una sola vez por folio.
            if ("EMITIDO".equals(n.status()) && n.folio() != null) {
                int seq = reversalSeq(n.reversalKey());
                if (creditNotePdfStore.storedFolio(documentId, seq).filter(n.folio()::equals).isEmpty()) {
                    outboxService.enqueueCreditNotePdf(orderRepository.getReferenceById(orderId), payload.companyId(),
                            seq, n.folio());
                }
            }
        }
        if (hasPdf(payload.status(), payload.folio())) {
            // §6.7: el PDF se trae después, por el outbox. El upsert limpió el contexto, así que la orden se vuelve a
            // tomar como referencia de este (la de la fila del outbox quedó separada).
            outboxService.enqueueSaleDocumentPdf(orderRepository.getReferenceById(orderId), payload.companyId(),
                    payload.documentVersion());
        }
        if (PosDocumentStatus.EMITIDO.name().equals(payload.status()) && payload.folio() != null) {
            // Punto abierto 5: la tienda le manda la boleta al comprador por su servicio de correo (V49), con el PDF.
            // Si lo hace o no se decide al enviarlo; el correo espera a que el PDF llegue.
            outboxService.enqueueSaleDocumentEmail(orderRepository.getReferenceById(orderId), payload.companyId(),
                    payload.folio());
        }
        return new Outcome(Kind.APPLIED, inboundLog.success(log), null);
    }

    /** El aviso trae todas las notas de la venta: las anteriores de ese documento se reemplazan por estas. */
    private Long replaceCreditNotes(Long orderId, SaleDocumentPayload payload) {
        OrderPosDocument document = documentRepository.findByOrderIdAndCompanyId(orderId, payload.companyId())
                .orElseThrow(() -> new IllegalStateException("El documento recién guardado no está"));
        creditNoteRepository.deleteByDocumentId(document.getId());
        OrderPosDocument reference = documentRepository.getReferenceById(document.getId());
        creditNoteRepository.saveAll(payload.creditNotes().stream().map(n -> OrderPosCreditNote.builder()
                .document(reference)
                .reversalKey(n.reversalKey())
                .reversalSeq(reversalSeq(n.reversalKey()))
                .folio(n.folio())
                .status(n.status())
                .total(BigDecimal.valueOf(n.total()))
                .siiStatus(trimToNull(n.siiStatus(), 40))
                .issuedAt(n.issuedAt() == null ? null : n.issuedAt().toInstant())
                .errorMessage("ERROR".equals(n.status()) ? trimToNull(n.error(), MAX_ERROR_LENGTH) : null)
                .build()).toList());
        return document.getId();
    }

    /** El {@code n} de {@code <venta>:R<n>}; la clave ya pasó por {@link #validate}. */
    static int reversalSeq(String reversalKey) {
        Matcher m = REVERSAL_KEY.matcher(reversalKey);
        if (!m.matches()) {
            throw new IllegalArgumentException("Clave de reversa inválida");
        }
        return Integer.parseInt(m.group(2));
    }

    /**
     * Solo un documento emitido o anulado tiene PDF; uno pendiente o en error, no (AlfozAPI respondería 409). Un DTE
     * anulado sin folio se canceló antes de emitirse (reversa total, contrato v2 §9): tampoco tiene.
     */
    public static boolean hasPdf(String status, Long folio) {
        return PosDocumentStatus.EMITIDO.name().equals(status)
                || (PosDocumentStatus.ANULADO.name().equals(status) && folio != null);
    }

    /** Mensajes fijos: nunca repiten lo recibido (contrato v1 §11). */
    static Optional<String> validate(SaleDocumentPayload p) {
        if (p.idempotencyKey() == null || p.idempotencyKey().isBlank()) {
            return Optional.of("Falta idempotency_key");
        }
        if (p.documentVersion() == null || p.documentVersion() < 0) {
            return Optional.of("Falta document_version o es negativa");
        }
        PosDocumentStatus status;
        try {
            status = p.status() == null ? null : PosDocumentStatus.valueOf(p.status());
        } catch (IllegalArgumentException e) {
            status = null;
        }
        if (status == null) {
            return Optional.of("document.estado debe ser PENDIENTE, EMITIDO, ERROR o ANULADO");
        }
        if (p.type() != null && !TYPES.contains(p.type())) {
            return Optional.of("document.tipo debe ser 999, 39 o 41");
        }
        if (p.expectedType() != null && !EXPECTED_TYPES.contains(p.expectedType())) {
            return Optional.of("document.tipo_previsto debe ser 39 o 41");
        }
        if (status == PosDocumentStatus.EMITIDO && (p.type() == null || p.folio() == null)) {
            return Optional.of("Un documento emitido o anulado lleva tipo y folio");
        }
        // Anulado: o el documento emitido (tipo y folio) o un DTE cancelado antes de emitirse (contrato v2 §9: solo el
        // tipo previsto, sin tipo ni folio).
        if (status == PosDocumentStatus.ANULADO && (p.type() == null) != (p.folio() == null)) {
            return Optional.of("Un documento emitido o anulado lleva tipo y folio");
        }
        if (status == PosDocumentStatus.ANULADO && p.type() == null && p.expectedType() == null) {
            return Optional.of("Un documento anulado sin emitir lleva tipo_previsto");
        }
        if (p.folio() != null && p.folio() <= 0) {
            return Optional.of("document.folio debe ser positivo");
        }
        return validateCreditNotes(p.idempotencyKey(), p.creditNotes());
    }

    /** Contrato v2 §9. Cada nota es de una reversa de esta venta, una vez, y emitida lleva folio. */
    static Optional<String> validateCreditNotes(String saleKey, List<SaleDocumentPayload.CreditNote> notes) {
        Set<String> keys = new HashSet<>();
        for (SaleDocumentPayload.CreditNote n : notes) {
            if (n == null || n.reversalKey() == null) {
                return Optional.of("credit_notes: falta reversal_key");
            }
            Matcher m = REVERSAL_KEY.matcher(n.reversalKey());
            if (!m.matches() || !m.group(1).equals(saleKey)) {
                return Optional.of("credit_notes: reversal_key tiene que ser {idempotency_key}:R{n}");
            }
            if (!keys.add(n.reversalKey())) {
                return Optional.of("credit_notes: reversal_key repetida");
            }
            if (n.type() == null || n.type() != OrderPosCreditNote.TYPE) {
                return Optional.of("credit_notes: tipo debe ser 61");
            }
            if (n.status() == null || !CREDIT_NOTE_STATUSES.contains(n.status())) {
                return Optional.of("credit_notes: estado debe ser PENDIENTE, EMITIDO o ERROR");
            }
            if ("EMITIDO".equals(n.status()) && n.folio() == null) {
                return Optional.of("credit_notes: una nota emitida lleva folio");
            }
            if (n.folio() != null && n.folio() <= 0) {
                return Optional.of("credit_notes: folio debe ser positivo");
            }
            if (n.total() == null || n.total() < 0) {
                return Optional.of("credit_notes: falta total o es negativo");
            }
        }
        return Optional.empty();
    }

    /** Lo que queda en sync_webhook_logs: el aviso entero, que no trae datos del comprador. */
    private static Map<String, Object> logPayload(SaleDocumentPayload p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("idempotency_key", p.idempotencyKey());
        m.put("sale_id", p.saleId());
        m.put("document_version", p.documentVersion());
        m.put("tipo", p.type());
        m.put("tipo_previsto", p.expectedType());
        m.put("folio", p.folio());
        m.put("estado", p.status());
        m.put("estado_sii", p.siiStatus());
        m.put("emitido_at", p.issuedAt() == null ? null : p.issuedAt().toString());
        m.put("error", trimToNull(p.error(), MAX_ERROR_LENGTH));
        if (!p.creditNotes().isEmpty()) {
            m.put("credit_notes", p.creditNotes().stream().map(n -> {
                Map<String, Object> note = new LinkedHashMap<>();
                note.put("reversal_key", n.reversalKey());
                note.put("folio", n.folio());
                note.put("estado", n.status());
                note.put("total", n.total());
                return note;
            }).toList());
        }
        return m;
    }

    private static Short shortOrNull(Integer value) {
        return value == null ? null : value.shortValue();
    }

    private static String trimToNull(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String t = value.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
