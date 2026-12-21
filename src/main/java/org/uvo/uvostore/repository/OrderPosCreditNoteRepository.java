package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.uvo.uvostore.entity.order.OrderPosCreditNote;

import java.util.Collection;
import java.util.List;

/** Contrato v2 §9. Las notas de crédito de los documentos del POS de una orden (V54). */
public interface OrderPosCreditNoteRepository extends JpaRepository<OrderPosCreditNote, Long> {

    List<OrderPosCreditNote> findByDocumentIdInOrderByReversalSeqAsc(Collection<Long> documentIds);

    /** El aviso trae la lista completa: antes de guardarla se quita la anterior de ese documento. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM OrderPosCreditNote n WHERE n.document.id = :documentId")
    int deleteByDocumentId(@Param("documentId") Long documentId);
}
