package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.uvo.uvostore.entity.order.OrderPosDocumentPdf;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** S12. Los PDF de los documentos del POS (V44). */
public interface OrderPosDocumentPdfRepository extends JpaRepository<OrderPosDocumentPdf, Long> {

    /** Qué documentos ya tienen PDF, sin leer los bytes: para el detalle de la orden. */
    @Query("SELECT p.documentId FROM OrderPosDocumentPdf p WHERE p.documentId IN :documentIds")
    List<Long> findDocumentIdsWithPdf(@Param("documentIds") Collection<Long> documentIds);

    /** La versión del documento del PDF guardado, sin leer los bytes. */
    @Query("SELECT p.documentVersion FROM OrderPosDocumentPdf p WHERE p.documentId = :documentId")
    Optional<Integer> findVersionByDocumentId(@Param("documentId") Long documentId);

    /**
     * Guarda el PDF del documento, o lo reemplaza si {@code version} es igual o mayor que la del guardado. Devuelve 1
     * si escribió y 0 si había uno de una versión mayor: una descarga atrasada no pisa el PDF de un documento anulado
     * después. Una sola sentencia, por la misma razón que {@code OrderPosDocumentRepository.upsertIfNewer}.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO order_pos_document_pdfs (document_id, document_version, content, content_sha256, size_bytes,
                                                 fetched_at)
            VALUES (:documentId, :version, :content, :sha256, :size, now())
            ON CONFLICT (document_id) DO UPDATE SET
                document_version = EXCLUDED.document_version, content = EXCLUDED.content,
                content_sha256 = EXCLUDED.content_sha256, size_bytes = EXCLUDED.size_bytes,
                fetched_at = EXCLUDED.fetched_at
            WHERE order_pos_document_pdfs.document_version <= EXCLUDED.document_version
            """, nativeQuery = true)
    int upsertIfNotOlder(@Param("documentId") Long documentId, @Param("version") int version,
                         @Param("content") byte[] content, @Param("sha256") String sha256, @Param("size") int size);
}
