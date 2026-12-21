package org.uvo.uvostore.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.uvo.uvostore.entity.outbox.OutboxMessage;
import org.uvo.uvostore.entity.outbox.enums.OutboxStatus;
import org.uvo.uvostore.entity.outbox.enums.OutboxType;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * PROD-13b. Las consultas del despachador recorren todas las tiendas a propósito —es un trabajo
 * programado que fija el tenant fila a fila—, y {@code join fetch} de la tienda (y de la orden, si la hay) porque
 * se consumen fuera de toda sesión.
 *
 * <p>Los cambios de estado son UPDATE condicionados, y el número de filas afectadas es la única respuesta
 * de fiar (el mismo criterio que C5 con el stock): el reclamo exige {@code PENDING}, y cerrar un intento
 * exige que la fila siga {@code IN_FLIGHT} con el mismo número de intentos, para que un proceso que se
 * quedó atrás no pise lo que ya decidió otro.
 */
@Repository
public interface OutboxMessageRepository extends JpaRepository<OutboxMessage, Long> {

    List<OutboxMessage> findByOrderIdOrderByIdAsc(Long orderId);

    /**
     * S12. La fila con la que la tienda mandó una venta al POS, por su clave ({@code pos:<orden>:<empresa>}). El aviso
     * {@code sale.document} trae esa clave de idempotencia: encontrar la fila prueba que la venta salió de esta tienda
     * hacia esa empresa, y da la orden.
     */
    Optional<OutboxMessage> findByStoreIdAndDedupKey(Long storeId, String dedupKey);

    /** S7. Las filas de un tipo de una orden (la venta al POS de cada empresa, para encolar su reversa). */
    List<OutboxMessage> findByOrderIdAndType(Long orderId, OutboxType type);

    /**
     * POS-4. De estos productos, los que tienen una venta web que esta empresa del POS todavía no registró: su
     * fila {@code POS_ORDER} sigue pendiente, en vuelo o fallida. Nuestro stock ya la descontó y el del POS no,
     * así que la conciliación no debe corregirlos hacia el POS: desharía la venta.
     *
     * <p>S7: una reversa ({@code POS_REVERSAL}) sin entregar cuenta igual: nuestro stock ya volvió y el del POS no.
     *
     * <p>{@code FAILED} cuenta igual: es una venta que el POS no tiene y que espera revisión manual (V25).
     * {@code SENT} y {@code SKIPPED} no: la primera ya está en el POS, y la segunda no se va a enviar.
     *
     * <p>F6 (V57): tampoco una venta que el POS <b>rechazó</b> ({@link OutboxMessage#isRejectedByPos}, misma regla
     * aquí). No la registró ni la va a registrar sola, así que sus unidades nunca salieron de su bodega: el stock del
     * POS es el real, y congelarlo dejaba la tienda ofreciendo unidades que no existen hasta que alguien la resolviera.
     */
    @Query("""
            select distinct i.product.id from OrderItem i, OutboxMessage m
            where m.order = i.order
              and m.type in (org.uvo.uvostore.entity.outbox.enums.OutboxType.POS_ORDER,
                             org.uvo.uvostore.entity.outbox.enums.OutboxType.POS_REVERSAL)
              and m.companyId = :companyId
              and m.status in (org.uvo.uvostore.entity.outbox.enums.OutboxStatus.PENDING,
                               org.uvo.uvostore.entity.outbox.enums.OutboxStatus.IN_FLIGHT,
                               org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED)
              and not (m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED
                       and m.posRejectionCode is not null
                       and m.posRejectionCode <> 'IDEMPOTENCY_CONFLICT')
              and i.product.id in :productIds
            """)
    List<Long> findProductsWithUnregisteredSales(@Param("companyId") Long companyId,
                                                 @Param("productIds") Collection<Long> productIds);

    @Query("""
            select m from OutboxMessage m
            join fetch m.store
            left join fetch m.order
            where m.type in :types
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.PENDING
              and m.nextAttemptAt <= :now
            order by m.id asc
            """)
    List<OutboxMessage> findDue(@Param("types") Collection<OutboxType> types, @Param("now") Instant now,
                                Pageable pageable);

    /** F4 (S2). Una fila para el intento directo, con lo que el despachador lee fuera de transaccion. */
    @Query("""
            select m from OutboxMessage m
            join fetch m.store
            left join fetch m.order
            where m.id = :id
            """)
    Optional<OutboxMessage> findForDelivery(@Param("id") Long id);

    /**
     * En vuelo desde antes de {@code cutoff}: más de lo que puede durar una llamada, así que el proceso que
     * la reclamó ya no está. Se cuenta por tiempo y no solo por el cerrojo consultivo, porque ese cerrojo se
     * suelta si se corta su conexión aunque la corrida siga viva.
     */
    @Query("""
            select m from OutboxMessage m
            join fetch m.store
            left join fetch m.order
            where m.type in :types
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.IN_FLIGHT
              and m.updatedAt < :cutoff
            order by m.id asc
            """)
    List<OutboxMessage> findOrphans(@Param("types") Collection<OutboxType> types, @Param("cutoff") Instant cutoff,
                                    Pageable pageable);

    @Modifying
    @Query("""
            update OutboxMessage m
            set m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.IN_FLIGHT,
                m.attempts = m.attempts + 1,
                m.updatedAt = :now
            where m.id = :id
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.PENDING
            """)
    int claim(@Param("id") Long id, @Param("now") Instant now);

    /** Cierre definitivo: {@code SENT}, {@code SKIPPED} o {@code FAILED}. */
    @Modifying
    @Query("""
            update OutboxMessage m
            set m.status = :status,
                m.lastError = :error,
                m.processedAt = :now,
                m.updatedAt = :now
            where m.id = :id
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.IN_FLIGHT
              and m.attempts = :attempts
            """)
    int finish(@Param("id") Long id, @Param("attempts") int attempts, @Param("status") OutboxStatus status,
               @Param("error") String error, @Param("now") Instant now);

    /**
     * IMP-08. Fija el cuerpo de una venta al POS, solo si todavía no tenía: una vez fijado no cambia nunca.
     * Devuelve 1 si lo fijó esta llamada.
     */
    @Modifying
    @Query("update OutboxMessage m set m.payload = :payload where m.id = :id and m.payload is null")
    int fixPayload(@Param("id") Long id, @Param("payload") String payload);

    /** F6 (V57). El código con que el POS rechazó la venta. */
    @Modifying
    @Query("update OutboxMessage m set m.posRejectionCode = :code where m.id = :id")
    int recordPosRejection(@Param("id") Long id, @Param("code") String code);

    /** IMP-08. El id de la venta en el POS, cuando la registró. */
    @Modifying
    @Query("update OutboxMessage m set m.posSaleId = :saleId where m.id = :id")
    int recordPosSale(@Param("id") Long id, @Param("saleId") Long saleId);

    /** De vuelta a la cola, para otro intento a partir de {@code nextAttemptAt}. */
    @Modifying
    @Query("""
            update OutboxMessage m
            set m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.PENDING,
                m.lastError = :error,
                m.nextAttemptAt = :nextAttemptAt,
                m.updatedAt = :now
            where m.id = :id
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.IN_FLIGHT
              and m.attempts = :attempts
            """)
    int reschedule(@Param("id") Long id, @Param("attempts") int attempts, @Param("error") String error,
                   @Param("nextAttemptAt") Instant nextAttemptAt, @Param("now") Instant now);

    /**
     * PROD-23. Lo que el outbox todavía tiene que entregar por una tienda (la venta al POS, los correos de las
     * órdenes). Cerrar con algo aquí borraría la conexión con el POS antes de que la venta llegue.
     *
     * <p>IMP-06. Sin los correos de acceso: el cierre revoca a los administradores y borra sus tokens, así que esas
     * filas se omitirán solas al entregarse, y no hay motivo para que retengan el cierre.
     */
    @Query("""
            select count(m) from OutboxMessage m
            where m.store.id = :storeId
              and m.order is not null
              and m.status in (org.uvo.uvostore.entity.outbox.enums.OutboxStatus.PENDING,
                               org.uvo.uvostore.entity.outbox.enums.OutboxStatus.IN_FLIGHT)
            """)
    long countUnfinishedForStore(@Param("storeId") Long storeId);

    /**
     * GAP-04. Las entregas de una tienda que fallaron de forma definitiva y esperan a una persona: la página «Envíos
     * fallidos» del panel. Desde IMP-06 la fila tiene su tienda ({@code store_id}), y la lista incluye los correos
     * de acceso, que no tienen orden.
     */
    @Query(value = """
            select m from OutboxMessage m
            left join fetch m.order
            left join fetch m.user
            where m.store.id = :storeId
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED
            order by m.updatedAt desc, m.id desc
            """,
            countQuery = """
            select count(m) from OutboxMessage m
            where m.store.id = :storeId
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED
            """)
    Page<OutboxMessage> findFailedForStore(@Param("storeId") Long storeId, Pageable pageable);

    @Query("""
            select count(m) from OutboxMessage m
            where m.store.id = :storeId
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED
            """)
    long countFailedForStore(@Param("storeId") Long storeId);

    @Query("""
            select m from OutboxMessage m
            left join fetch m.order
            left join fetch m.user
            where m.id = :id
              and m.store.id = :storeId
            """)
    Optional<OutboxMessage> findForStore(@Param("id") Long id, @Param("storeId") Long storeId);

    /**
     * IMP-06. Los correos de acceso fallidos de todas las tiendas, o de una ({@code storeId} no nulo), para la API de
     * plataforma: el dueño de una tienda nueva cuya invitación no salió no tiene panel donde verlo. Con
     * {@code storeId} nulo recorre todas las tiendas a propósito: solo la llama la API de plataforma.
     */
    @Query(value = """
            select m from OutboxMessage m
            join fetch m.store
            join fetch m.user
            where m.type in (org.uvo.uvostore.entity.outbox.enums.OutboxType.ADMIN_INVITATION_EMAIL,
                             org.uvo.uvostore.entity.outbox.enums.OutboxType.PASSWORD_RESET_EMAIL)
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED
              and (:storeId is null or m.store.id = :storeId)
            order by m.updatedAt desc, m.id desc
            """,
            countQuery = """
            select count(m) from OutboxMessage m
            where m.type in (org.uvo.uvostore.entity.outbox.enums.OutboxType.ADMIN_INVITATION_EMAIL,
                             org.uvo.uvostore.entity.outbox.enums.OutboxType.PASSWORD_RESET_EMAIL)
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED
              and (:storeId is null or m.store.id = :storeId)
            """)
    Page<OutboxMessage> findFailedAccessEmails(@Param("storeId") Long storeId, Pageable pageable);

    /** IMP-06. Un correo de acceso de cualquier tienda, para la API de plataforma; vacío si la fila es de una orden. */
    @Query("""
            select m from OutboxMessage m
            join fetch m.store
            join fetch m.user
            where m.id = :id
              and m.type in (org.uvo.uvostore.entity.outbox.enums.OutboxType.ADMIN_INVITATION_EMAIL,
                             org.uvo.uvostore.entity.outbox.enums.OutboxType.PASSWORD_RESET_EMAIL)
            """)
    Optional<OutboxMessage> findAccessEmail(@Param("id") Long id);

    /** IMP-06. Las filas de acceso de un usuario, de la más nueva a la más vieja (pruebas y diagnóstico). */
    List<OutboxMessage> findByUserIdOrderByIdDesc(Long userId);

    /**
     * GAP-04. Reintento desde el panel: de vuelta a la cola sin tocar {@code attempts}, que es lo que el despachador
     * compara al cerrar el intento. Exige {@code FAILED}, y como el despachador nunca escribe en una fila así, no hace
     * falta cerrojo: de dos operadores a la vez, uno recibe 1 y el otro 0.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            update OutboxMessage m
            set m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.PENDING,
                m.posRejectionCode = null,
                m.nextAttemptAt = :now,
                m.requeuedAt = :now,
                m.updatedAt = :now
            where m.id = :id
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED
            """)
    int requeue(@Param("id") Long id, @Param("now") Instant now);

    /** GAP-04. Cierre a mano, sin reenviar: ya se resolvió por otra vía. Mismo guard que {@link #requeue}. */
    @Modifying(flushAutomatically = true)
    @Query("""
            update OutboxMessage m
            set m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.SKIPPED,
                m.lastError = :detail,
                m.processedAt = :now,
                m.updatedAt = :now
            where m.id = :id
              and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED
            """)
    int resolveManually(@Param("id") Long id, @Param("detail") String detail, @Param("now") Instant now);

    /**
     * PROD-15b. Lo que el outbox tiene en cola ({@code PENDING}, {@code IN_FLIGHT}) y lo que falló de forma definitiva
     * ({@code FAILED}), en todas las tiendas, por tipo y estado, con la fila más vieja de cada grupo. Una sola
     * consulta para todos los gauges del outbox ({@code OperationalBacklogMetrics}); el canal sale del tipo.
     *
     * @return filas {@code [OutboxType, OutboxStatus, Long count, Instant oldestCreatedAt]}
     */
    @Query("""
            select m.type, m.status, count(m), min(m.createdAt) from OutboxMessage m
            where m.status in (org.uvo.uvostore.entity.outbox.enums.OutboxStatus.PENDING,
                               org.uvo.uvostore.entity.outbox.enums.OutboxStatus.IN_FLIGHT,
                               org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED)
            group by m.type, m.status
            """)
    List<Object[]> countBacklogByTypeAndStatus();

    /**
     * IMP-09. Lo que el outbox no terminó (en cola, en vuelo o fallido), con su tienda y su orden, para el informe de
     * recuperación. En una base restaurada, cualquiera de estas filas pudo haberse entregado después del respaldo.
     */
    @Query("""
            select m from OutboxMessage m
            join fetch m.store
            left join fetch m.order
            where m.status in (org.uvo.uvostore.entity.outbox.enums.OutboxStatus.PENDING,
                               org.uvo.uvostore.entity.outbox.enums.OutboxStatus.IN_FLIGHT,
                               org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED)
            order by m.store.id, m.id
            """)
    List<OutboxMessage> findUnfinishedForRecovery(Pageable pageable);

    /**
     * IMP-09. Retiene lo que el respaldo traía en cola o en vuelo: pasa a {@code FAILED} con el motivo, sin tocar
     * {@code attempts}, y queda en «Envíos fallidos» para que una persona lo reintente (si comprobó que no se entregó)
     * o lo cierre (si ya se entregó). Solo las filas creadas hasta {@code restoredAt}: lo que se encole después, en el
     * propio modo recuperación (un reembolso externo), no venía del respaldo.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update OutboxMessage m
            set m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED,
                m.lastError = :reason,
                m.updatedAt = :now
            where m.status in (org.uvo.uvostore.entity.outbox.enums.OutboxStatus.PENDING,
                               org.uvo.uvostore.entity.outbox.enums.OutboxStatus.IN_FLIGHT)
              and m.createdAt <= :restoredAt
            """)
    int holdRestored(@Param("restoredAt") Instant restoredAt, @Param("reason") String reason, @Param("now") Instant now);
}
