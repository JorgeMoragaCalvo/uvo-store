package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.uvo.uvostore.entity.order.OrderPosDocument;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** S12. Los documentos del POS de una orden (V42). */
public interface OrderPosDocumentRepository extends JpaRepository<OrderPosDocument, Long> {

    List<OrderPosDocument> findByOrderIdOrderByCompanyIdAsc(Long orderId);

    /** El documento de la venta de una orden a una empresa: hay uno como máximo (UNIQUE en V42). */
    Optional<OrderPosDocument> findByOrderIdAndCompanyId(Long orderId, Long companyId);

    /** Un documento de esa orden: el panel lo pide por id, y la orden dice de qué tienda es. */
    Optional<OrderPosDocument> findByIdAndOrderId(Long id, Long orderId);

    /**
     * Crea el documento de la orden y la empresa, o lo reemplaza si {@code version} es mayor que la guardada. Devuelve
     * 1 si aplicó y 0 si la versión era igual o menor. Es una sola sentencia a propósito: con leer, comparar y
     * guardar, dos avisos que llegan juntos pueden dejar el más viejo (el patrón de C5).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO order_pos_documents (order_id, company_id, sale_id, document_version, doc_type, expected_type,
                                             folio, status, sii_status, issued_at, error_message, created_at, updated_at)
            VALUES (:orderId, :companyId, :saleId, :version, :docType, :expectedType, :folio, :status, :siiStatus,
                    :issuedAt, :errorMessage, now(), now())
            ON CONFLICT (order_id, company_id) DO UPDATE SET
                sale_id = EXCLUDED.sale_id, document_version = EXCLUDED.document_version,
                doc_type = EXCLUDED.doc_type, expected_type = EXCLUDED.expected_type, folio = EXCLUDED.folio,
                status = EXCLUDED.status, sii_status = EXCLUDED.sii_status, issued_at = EXCLUDED.issued_at,
                error_message = EXCLUDED.error_message, updated_at = now()
            WHERE order_pos_documents.document_version < EXCLUDED.document_version
            """, nativeQuery = true)
    int upsertIfNewer(@Param("orderId") Long orderId, @Param("companyId") Long companyId,
                      @Param("saleId") Long saleId, @Param("version") int version, @Param("docType") Short docType,
                      @Param("expectedType") Short expectedType, @Param("folio") Long folio,
                      @Param("status") String status, @Param("siiStatus") String siiStatus,
                      @Param("issuedAt") Instant issuedAt, @Param("errorMessage") String errorMessage);
}
