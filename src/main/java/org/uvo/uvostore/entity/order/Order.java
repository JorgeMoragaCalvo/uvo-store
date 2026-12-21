package org.uvo.uvostore.entity.order;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
import org.uvo.uvostore.entity.common.Address;
import org.uvo.uvostore.entity.customer.Customer;
import org.uvo.uvostore.entity.order.enums.FulfillmentStatus;
import org.uvo.uvostore.entity.order.enums.OrderStatus;
import org.uvo.uvostore.entity.order.enums.PaymentMethodType;
import org.uvo.uvostore.entity.order.enums.PaymentStatus;
import org.uvo.uvostore.entity.shipping.ShippingMethod;
import org.uvo.uvostore.entity.shipping.ShippingRate;
import org.uvo.uvostore.entity.shipping.ShippingZone;
import org.uvo.uvostore.entity.shipping.enums.ShippingMethodType;
import org.uvo.uvostore.entity.tenant.Store;

@Entity
@Table(name = "orders")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @Column(name = "order_number", nullable = false, unique = true)
    private String orderNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private Customer customer;

    // Guest-friendly snapshot fields — populated even when customer is null.
    @Column(name = "customer_email", nullable = false)
    private String customerEmail;

    @Column(name = "customer_first_name", nullable = false)
    private String customerFirstName;

    @Column(name = "customer_last_name", nullable = false)
    private String customerLastName;

    @Column(name = "customer_phone")
    private String customerPhone;

    /**
     * S12 (V50). El RUT que el comprador dio para su boleta, normalizado ({@code 12345678-5}); nulo = consumidor final.
     * Viaja al POS en el bloque {@code buyer} de la venta. Dato personal: nunca a logs ni al seguimiento público.
     */
    @Column(name = "buyer_tax_id", length = 12)
    private String buyerTaxId;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal subtotal;

    @Column(name = "discount_amount", nullable = false, precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal discountAmount = BigDecimal.ZERO;

    @Column(name = "shipping_cost", nullable = false, precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal shippingCost = BigDecimal.ZERO;

    @Column(name = "tax_amount", nullable = false, precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal taxAmount = BigDecimal.ZERO;

    /**
     * GAP-05. Cómo suman los montos de esta orden. {@code true} con precios con IVA incluido: el subtotal y el
     * descuento van como los vio el comprador y el IVA está contenido, {@code subtotal − descuento + envío = total}.
     * {@code false}: el IVA se suma, {@code subtotal − descuento + IVA + envío = total}. Se guarda en la orden y no se
     * lee del ajuste porque el ajuste puede cambiar después.
     */
    @Column(name = "tax_included", nullable = false)
    @Builder.Default
    private boolean taxIncluded = false;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal total;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private OrderStatus status = OrderStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false)
    @Builder.Default
    private PaymentStatus paymentStatus = PaymentStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "fulfillment_status", nullable = false)
    @Builder.Default
    private FulfillmentStatus fulfillmentStatus = FulfillmentStatus.UNFULFILLED;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method")
    private PaymentMethodType paymentMethod;

    @Column(name = "payment_id")
    private String paymentId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payment_data", columnDefinition = "jsonb")
    private Map<String, Object> paymentData;

    @Column(name = "stripe_checkout_session_id")
    private String stripeCheckoutSessionId;

    @Column(name = "stripe_payment_intent_id")
    private String stripePaymentIntentId;

    @Column(name = "stripe_customer_id")
    private String stripeCustomerId;

    // Legacy free-text column, no relation attached in the source app —
    // superseded by shippingMethodRef. Kept for schema fidelity.
    @Column(name = "shipping_method")
    private String shippingMethod;

    // Source verification: the live column type is ambiguous (created as
    // non-nullable JSON, a later migration's attempt to redefine it as a
    // nullable string is a no-op guarded by Schema::hasColumn). Mapped as a
    // single jsonb column here — verify against information_schema before
    // writing the Flyway migration for this column.
    @Embedded
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "shipping_address", columnDefinition = "jsonb")
    private Address shippingAddress;

    @Embedded
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "billing_address", columnDefinition = "jsonb")
    private Address billingAddress;

    @Column(name = "shipping_commune")
    private String shippingCommune;

    @Column(name = "shipping_region")
    private String shippingRegion;

    @Column(name = "shipping_postal_code")
    private String shippingPostalCode;

    @Column(name = "shipping_notes", columnDefinition = "text")
    private String shippingNotes;

    @Column(name = "tracking_number")
    private String trackingNumber;

    @Column(name = "tracking_url")
    private String trackingUrl;

    @Column(name = "total_weight", precision = 10, scale = 2)
    private BigDecimal totalWeight;

    // PROD-13a: lo escribe markPaid. Es la referencia del barrido de stock (StockRecoveryJob), que deja
    // un margen tras el pago antes de tocar la orden para no competir con StockDecrementListener.
    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "shipped_at")
    private Instant shippedAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    // PROD-13b: pos_synced, sync_attempts y last_sync_error se fueron en V25. Qué se envió al POS, cuántas
    // veces y con qué error vive ahora en outbox_messages, una fila por empresa.
    @Column(name = "pos_order_id")
    private String posOrderId;

    // C5: stock moves on payment confirmation and comes back on cancellation, and four different
    // paths can cancel an order (OrderStatusService.markCancelled/markPaymentFailed,
    // AdminOrderService.cancelOrder/updateStatus). These flags are what stops a second cancellation
    // from inventing inventory — see OrderInventoryService.
    @Column(name = "stock_applied", nullable = false)
    @Builder.Default
    private boolean stockApplied = false;

    @Column(name = "stock_restored", nullable = false)
    @Builder.Default
    private boolean stockRestored = false;

    // GAP-03 (V32): cobrada, pero alguna línea no se pudo descontar al confirmar el pago. Bloquea el despacho hasta
    // que se reintente el descuento o se libere con una nota (AdminOrderService). No dice qué líneas: eso lo dice
    // OrderItem.stockApplied de cada una.
    @Column(name = "stock_shortage", nullable = false)
    @Builder.Default
    private boolean stockShortage = false;

    @Column(columnDefinition = "text")
    private String notes;

    @Column(name = "customer_notes", columnDefinition = "text")
    private String customerNotes;

    // V47. El día de entrega o de retiro que eligió el comprador; null si su método no lo pide.
    @Column(name = "delivery_date")
    private java.time.LocalDate deliveryDate;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "store_id")
    private Store store;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "coupon_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private Coupon coupon;

    // Snapshot of the coupon code at the time of order, independent of the coupon FK.
    @Column(name = "coupon_code")
    private String couponCode;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shipping_zone_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private ShippingZone shippingZone;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shipping_method_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private ShippingMethod shippingMethodRef;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shipping_rate_id")
    @OnDelete(action = OnDeleteAction.SET_NULL)
    private ShippingRate shippingRate;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<OrderItem> items = new ArrayList<>();

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("createdAt DESC")
    @Builder.Default
    private List<OrderStatusHistory> statusHistory = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    /** Etapa 5 por rubro. El comprador eligió retirarla en la tienda: no se despacha. */
    public boolean isPickup() {
        return shippingMethodRef != null && shippingMethodRef.getType() == ShippingMethodType.PICKUP;
    }
}
