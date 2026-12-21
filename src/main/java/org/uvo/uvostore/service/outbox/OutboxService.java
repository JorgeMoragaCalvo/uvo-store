package org.uvo.uvostore.service.outbox;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.config.LogContext;
import org.uvo.uvostore.entity.customer.Customer;
import org.uvo.uvostore.entity.order.Order;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxStatus;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.repository.OutboxMessageRepository;
import org.uvo.uvostore.service.customer.CustomerAccountsPolicy;
import org.uvo.uvostore.service.pos.PosOrderNotifier;
import org.uvo.uvostore.service.pos.PosOrderPayloadMapper;

import java.time.Instant;

/**
 * PROD-13b. Escribe los efectos de una orden en el outbox, <b>dentro de la transacción que los origina</b>
 * ({@code MANDATORY}): si esa transacción se deshace, el efecto también, y si se confirma, sobrevive a
 * cualquier caída posterior. Fuera de una transacción esto no tendría sentido, así que se niega.
 *
 * <p>Cada fila es un INSERT simple contra un {@code dedup_key} único. No se comprueba antes ni se usa
 * {@code ON CONFLICT}: si dos transacciones intentan encolar lo mismo, la segunda debe fallar entera, que es
 * lo que impide que un mismo pago produzca dos ventas en el POS.
 */
@Service
public class OutboxService {

    private final OutboxMessageRepository repository;
    private final PosOrderNotifier posNotifier;
    private final CustomerAccountsPolicy accountsPolicy;

    public OutboxService(OutboxMessageRepository repository, PosOrderNotifier posNotifier,
                         CustomerAccountsPolicy accountsPolicy) {
        this.repository = repository;
        this.posNotifier = posNotifier;
        this.accountsPolicy = accountsPolicy;
    }

    /**
     * Lo que sigue a crear una orden. Lo llama el checkout solo para una orden nueva: la reutilización de un
     * reintento (F15) no vuelve a encolar, o el comprador recibiría dos acuses.
     *
     * <p>F07: de aquí no cuelga nada que dependa del pago —ni la venta al POS, que emite un documento, ni el
     * correo de compra—: el pedido se ha hecho, no se ha pagado.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueOrderPlaced(Order order, Customer customer) {
        enqueue(order, OutboxType.ORDER_PLACED_EMAIL, null, "email:placed:" + order.getId());
        // F24 / PROD-07: la invitación solo existe con las cuentas encendidas y para un invitado que sigue
        // sin cuenta. Se vuelve a comprobar al enviarla (OrderEmailComposer.customerInvitation).
        if (accountsPolicy.isEnabled() && customer != null
                && customer.getInvitationToken() != null && customer.getPassword() == null) {
            enqueue(order, OutboxType.CUSTOMER_INVITATION_EMAIL, null, "email:invitation:" + order.getId());
        }
    }

    /**
     * La clave de deduplicación de la fila {@code POS_ORDER} de una venta, a partir de su clave de idempotencia ante el
     * POS. S12 la usa al revés: el aviso {@code sale.document} trae la clave y con ella se encuentra la fila.
     */
    public static String posOrderDedupKey(String idempotencyKey) {
        return "pos:" + idempotencyKey;
    }

    /**
     * Lo que sigue a un pago confirmado. Lo llama {@code OrderStatusServiceImpl.markPaid} justo después de
     * pasar la orden a PAID, y nunca en sus salidas tempranas (ya pagada, descuadre de monto): una orden que
     * no se cobró no registra ninguna venta ni da las gracias por una compra.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueuePaymentConfirmed(Order order) {
        // Primero la venta al POS: es el maestro del stock (PROD-13b, "orden interno").
        for (Long companyId : posNotifier.companiesToNotify(order)) {
            enqueue(order, OutboxType.POS_ORDER, companyId,
                    posOrderDedupKey(PosOrderPayloadMapper.idempotencyKey(order.getOrderNumber(), companyId)));
        }
        enqueue(order, OutboxType.ORDER_CONFIRMATION_EMAIL, null, "email:confirmation:" + order.getId());
    }

    /**
     * S12, contrato v2 §6.7. Traer del POS el PDF del documento de una venta, en la misma transacción que guarda el
     * aviso {@code sale.document} que lo dio por emitido o anulado. Una fila por versión: un aviso nuevo da otra, y la
     * vieja se omite al entregarse porque su versión ya no es la del documento.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueSaleDocumentPdf(Order order, Long companyId, int documentVersion) {
        enqueue(order, OutboxType.POS_DOCUMENT_PDF, companyId,
                saleDocumentPdfDedupKey(order.getId(), companyId, documentVersion));
    }

    public static String saleDocumentPdfDedupKey(Long orderId, Long companyId, int documentVersion) {
        return "posdoc:" + orderId + ":" + companyId + ":v" + documentVersion;
    }

    /**
     * Contrato v2 §9. Traer del POS el PDF de la nota de crédito {@code reversalSeq} del documento de la venta, ya
     * emitida con {@code folio}. Cada aviso trae todas las notas, así que la misma nota llega muchas veces: se encola
     * una sola vez por folio (la clave es única y un segundo INSERT abortaría la transacción del aviso).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueCreditNotePdf(Order order, Long companyId, int reversalSeq, long folio) {
        String dedupKey = creditNotePdfDedupKey(order.getId(), companyId, reversalSeq, folio);
        if (repository.findByStoreIdAndDedupKey(order.getStore().getId(), dedupKey).isPresent()) {
            return;
        }
        enqueue(order, OutboxType.POS_CREDIT_NOTE_PDF, companyId, dedupKey);
    }

    public static String creditNotePdfDedupKey(Long orderId, Long companyId, int reversalSeq, long folio) {
        return "posnc:" + orderId + ":" + companyId + ":R" + reversalSeq + ":f" + folio;
    }

    /** La reversa y el folio que pide una fila {@code POS_CREDIT_NOTE_PDF}; nulo si la clave no tiene esa forma. */
    public static long[] creditNotePdfTarget(String dedupKey) {
        if (dedupKey == null) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^posnc:\\d+:\\d+:R(\\d{1,5}):f(\\d{1,18})$")
                .matcher(dedupKey);
        return m.matches() ? new long[]{Long.parseLong(m.group(1)), Long.parseLong(m.group(2))} : null;
    }

    /**
     * S12, V49. El correo de la boleta al comprador, cuando el POS la emite con {@code folio}. Una vez por folio: cada
     * aviso repite el estado del documento. Si la tienda lo envía o no se decide al enviarlo, no aquí.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueSaleDocumentEmail(Order order, Long companyId, long folio) {
        String dedupKey = saleDocumentEmailDedupKey(order.getId(), companyId, folio);
        if (repository.findByStoreIdAndDedupKey(order.getStore().getId(), dedupKey).isPresent()) {
            return;
        }
        enqueue(order, OutboxType.SALE_DOCUMENT_EMAIL, companyId, dedupKey);
    }

    public static String saleDocumentEmailDedupKey(Long orderId, Long companyId, long folio) {
        return "docmail:" + orderId + ":" + companyId + ":f" + folio;
    }

    /** El folio que envía una fila {@code SALE_DOCUMENT_EMAIL}; nulo si la clave no tiene esa forma. */
    public static Long saleDocumentEmailFolio(String dedupKey) {
        if (dedupKey == null) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^docmail:\\d+:\\d+:f(\\d{1,18})$").matcher(dedupKey);
        return m.matches() ? Long.valueOf(m.group(1)) : null;
    }

    /** La versión que pide una fila {@code POS_DOCUMENT_PDF}, leída de su clave; nulo si la clave no tiene esa forma. */
    public static Integer saleDocumentPdfVersion(String dedupKey) {
        if (dedupKey == null || !dedupKey.startsWith("posdoc:")) {
            return null;
        }
        int at = dedupKey.lastIndexOf(":v");
        if (at < 0) {
            return null;
        }
        try {
            return Integer.valueOf(dedupKey.substring(at + 2));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * IMP-06. La invitación de un administrador a elegir su contraseña, en la misma transacción que acaba de emitir su
     * token ({@code AdminInvitationMailer.issue}): el alta, el reenvío, el dueño de una tienda nueva y la recuperación
     * de acceso del dueño. El usuario ya tiene que estar guardado.
     *
     * <p>La clave de deduplicación es la huella del token: emitir otro da otra fila, y la vieja se omitirá al
     * entregarse porque su token ya no es el vigente.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueAdminInvitation(User user) {
        enqueueAccess(user, OutboxType.ADMIN_INVITATION_EMAIL, user.getInvitationToken());
    }

    /** IMP-06. El enlace de «¿Olvidaste tu contraseña?», en la misma transacción que emite el token. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueuePasswordReset(User user) {
        enqueueAccess(user, OutboxType.PASSWORD_RESET_EMAIL, user.getPasswordResetToken());
    }

    private void enqueueAccess(User user, OutboxType type, String token) {
        if (user.getId() == null) {
            throw new IllegalStateException("El usuario tiene que estar guardado antes de encolar su correo");
        }
        String tokenHash = AccessTokenHash.of(token);
        Instant now = Instant.now();
        repository.save(OutboxMessage.builder()
                .store(user.getStore())
                .user(user)
                .tokenHash(tokenHash)
                .type(type)
                .dedupKey("access:" + type.name().toLowerCase() + ":" + tokenHash)
                .status(OutboxStatus.PENDING)
                .attempts(0)
                .nextAttemptAt(now)
                .createdAt(now)
                .updatedAt(now)
                .requestId(LogContext.requestId())
                .build());
    }

    private void enqueue(Order order, OutboxType type, Long companyId, String dedupKey) {
        Instant now = Instant.now();
        repository.save(OutboxMessage.builder()
                .order(order)
                .store(order.getStore())
                .type(type)
                .companyId(companyId)
                .dedupKey(dedupKey)
                .status(OutboxStatus.PENDING)
                .attempts(0)
                .nextAttemptAt(now)
                .createdAt(now)
                .updatedAt(now)
                // PROD-15b. Quien encola: el retorno o el webhook del pago, el panel, o la pasada de la
                // conciliación ("job-…"). Viaja al POS con la venta.
                .requestId(LogContext.requestId())
                .build());
    }
}
