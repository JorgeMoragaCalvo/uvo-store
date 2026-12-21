package org.uvo.uvostore.entity.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

/**
 * S12, contrato v2 §6.7. El PDF de un documento del POS ({@link OrderPosDocument}), traído por la tienda (V44). Vive en
 * la base y no en el almacenamiento de imágenes porque lleva el nombre y el RUT del comprador, y {@code /uploads} y el
 * bucket son de lectura pública.
 *
 * <p>De solo lectura, como el documento: lo escribe {@code OrderPosDocumentPdfRepository.upsertIfNotOlder}, en una
 * sentencia.
 */
@Entity
@Immutable
@Table(name = "order_pos_document_pdfs")
@Getter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class OrderPosDocumentPdf {

    @Id
    @EqualsAndHashCode.Include
    @Column(name = "document_id")
    private Long documentId;

    @Column(name = "document_version", nullable = false)
    private Integer documentVersion;

    @Column(name = "content", nullable = false, columnDefinition = "bytea")
    private byte[] content;

    @Column(name = "content_sha256", nullable = false, length = 64)
    private String contentSha256;

    @Column(name = "size_bytes", nullable = false)
    private Integer sizeBytes;

    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt;
}
