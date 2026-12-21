package org.uvo.uvostore.entity.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Contrato v2 §9. Una nota de crédito (tipo 61) que el POS emitió, o va a emitir, por una reversa de la venta web
 * (V54). Cuelga del documento de la venta; la escribe {@code PosSaleDocumentService} con cada aviso aplicado.
 */
@Entity
@Table(name = "order_pos_credit_notes")
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class OrderPosCreditNote {

    /** El SII le da a la nota de crédito electrónica el código 61. */
    public static final int TYPE = 61;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private OrderPosDocument document;

    @Column(name = "reversal_key", nullable = false, length = 160)
    private String reversalKey;

    @Column(name = "reversal_seq", nullable = false)
    private int reversalSeq;

    private Long folio;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(nullable = false, precision = 12)
    private BigDecimal total;

    @Column(name = "sii_status", length = 40)
    private String siiStatus;

    @Column(name = "issued_at")
    private Instant issuedAt;

    @Column(name = "error_message")
    private String errorMessage;
}
