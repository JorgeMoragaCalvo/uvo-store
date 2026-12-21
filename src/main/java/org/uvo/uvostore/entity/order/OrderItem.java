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
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;

@Entity
@Table(name = "order_items")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    @OnDelete(action = OnDeleteAction.RESTRICT)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_variation_id")
    @OnDelete(action = OnDeleteAction.RESTRICT)
    private ProductVariation variation;

    @Column(name = "pos_product_id")
    private String posProductId;

    @Column(name = "product_name", nullable = false)
    private String productName;

    @Column(name = "product_sku", nullable = false)
    private String productSku;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "variation_details", columnDefinition = "jsonb")
    private Map<String, String> variationDetails;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal subtotal;

    /**
     * GAP-05. La parte del descuento de la orden que le toca a esta línea, en proporción a su subtotal. Junto con
     * {@link #taxAmount} hace que las líneas sumen la orden: Σ descuento = {@code Order.discountAmount} y Σ IVA =
     * {@code Order.taxAmount}. El subtotal sigue siendo precio × cantidad, antes del descuento.
     */
    @Column(name = "discount_amount", nullable = false, precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal discountAmount = BigDecimal.ZERO;

    @Column(name = "tax_amount", nullable = false, precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal taxAmount = BigDecimal.ZERO;

    /**
     * F04. Si el stock de <b>esta</b> línea llegó a descontarse. El flag equivalente de la orden
     * ({@code Order.stockApplied}) dice que la orden ya pasó por el descuento, no que todas sus líneas
     * lo consiguieran: cada línea es su propio UPDATE condicional y cualquiera puede afectar cero
     * filas. Sin esta marca, la cancelación devolvía también las líneas que nunca se descontaron, y
     * eso no pierde inventario: lo inventa.
     */
    @Column(name = "stock_applied", nullable = false)
    private boolean stockApplied;

    /**
     * S7 (V53). Unidades de la línea que ya pasaron por una reversa, hayan vuelto a bodega o no. La restauración de
     * stock de una cancelación o un reembolso total devuelve solo {@code quantity - returnedQuantity}.
     */
    @Column(name = "returned_quantity", nullable = false)
    private int returnedQuantity;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;
}
