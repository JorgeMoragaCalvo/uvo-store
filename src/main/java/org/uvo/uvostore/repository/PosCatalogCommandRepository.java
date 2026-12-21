package org.uvo.uvostore.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.uvo.uvostore.entity.pos.PosCatalogCommand;

/**
 * F4. Los comandos de catálogo de la tienda al POS. La entidad no tiene tienda propia: cada consulta es por su
 * producto (ya dentro de una tienda) o por el UUID del comando, que solo conoce quien lo generó.
 */
public interface PosCatalogCommandRepository extends JpaRepository<PosCatalogCommand, Long> {

    /** F6: métricas de todo el sistema (los comandos en conflicto o rechazados que esperan a una persona). */
    long countByStatus(PosCatalogCommand.Status status);

    Optional<PosCatalogCommand> findByCommandId(String commandId);

    List<PosCatalogCommand> findByProductIdAndStatusInOrderByIdDesc(Long productId,
                                                                    Collection<PosCatalogCommand.Status> statuses);

    /** La insignia de la lista: los comandos abiertos o rechazados de una página de productos. */
    List<PosCatalogCommand> findByProductIdInAndStatusInOrderByIdDesc(Collection<Long> productIds,
                                                                      Collection<PosCatalogCommand.Status> statuses);

    List<PosCatalogCommand> findByCategoryIdAndStatusInOrderByIdDesc(Long categoryId,
                                                                     Collection<PosCatalogCommand.Status> statuses);

    /**
     * S9. Los comandos que siguen pendientes aquí pero cuya fila del outbox ya se rindió ({@code FAILED}): la
     * conciliación le pregunta al POS qué pasó con cada uno.
     */
    @org.springframework.data.jpa.repository.Query("select c from PosCatalogCommand c where c.companyId = :companyId "
            + "and c.status = org.uvo.uvostore.entity.pos.PosCatalogCommand.Status.PENDING and exists ("
            + "select 1 from OutboxMessage m where m.dedupKey = concat('poscmd:', c.commandId) "
            + "and m.status = org.uvo.uvostore.entity.outbox.enums.OutboxStatus.FAILED)")
    List<PosCatalogCommand> findStuckByCompanyId(@org.springframework.data.repository.query.Param("companyId") Long companyId);
}
