package org.uvo.uvostore.entity.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.uvo.uvostore.entity.order.enums.PosDocumentStatus;

import java.time.Instant;

/**
 * S12, contrato v2 §8.3. El documento tributario (999, 39 o 41) que el POS emitió por la venta web de una orden, uno
 * por empresa (V42). Solo se lee desde JPA: lo escribe {@code OrderPosDocumentRepository.upsertIfNewer}, una sola
 * sentencia condicionada a la versión, para que dos avisos simultáneos no se pisen ni uno viejo pise a uno nuevo.
 */
@Entity
@Immutable
@Table(name = "order_pos_documents")
@Getter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class OrderPosDocument {

    @Id
    @EqualsAndHashCode.Include
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "sale_id")
    private Long saleId;

    @Column(name = "document_version", nullable = false)
    private Integer documentVersion;

    /** 999, 39 o 41; nulo mientras el DTE está pendiente. */
    @Column(name = "doc_type")
    private Short docType;

    /** 39 o 41: lo que AlfozAPI emitirá, mientras {@link #docType} sea nulo. */
    @Column(name = "expected_type")
    private Short expectedType;

    private Long folio;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PosDocumentStatus status;

    @Column(name = "sii_status", length = 40)
    private String siiStatus;

    @Column(name = "issued_at")
    private Instant issuedAt;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
