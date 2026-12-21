package org.uvo.uvostore.entity.pos;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.uvo.uvostore.entity.catalog.Product;

/**
 * F4 (S2, S3; contrato v2 §6). Una edición del panel sobre un producto del POS, enviada como comando a AlfozAPI.
 *
 * <p>Guarda lo que vio el administrador ({@code baseVersion}, {@code baseValues}) y lo que pidió ({@code changes}),
 * con los nombres del contrato ({@code name}, {@code sku}, {@code price}). Con eso la tienda funde por campo un
 * {@code 409 VERSION_CONFLICT} (plan §3.2): reaplica sola lo que no choca y deja a una persona lo que sí.
 *
 * <p>No tiene tienda propia: la hereda del producto, como {@code outbox_messages} de la orden.
 */
@Entity
@Table(name = "pos_catalog_commands")
@Getter
@Setter
@NoArgsConstructor
public class PosCatalogCommand {

    public enum Kind {
        /** {@code PATCH products/{id}}: nombre, SKU o precio (§6.3). */
        PRODUCT_EDIT,
        /** {@code POST products}: un producto de la tienda que aún no existe en el POS (§6.2). */
        PRODUCT_CREATE,
        /** {@code POST stock/adjustments}: un movimiento con motivo (§7). */
        STOCK_ADJUST,
        /** {@code POST categories} (§6.5). */
        CATEGORY_CREATE,
        /** Contrato v2 §6.5: {@code PATCH categories/{id}} con {@code name} y/o {@code active}. */
        CATEGORY_EDIT,
        /** Contrato v2 §6.4: {@code POST products/{id}/discontinue}. */
        PRODUCT_DISCONTINUE,
        /** Contrato v2 §6.4: {@code POST products/{id}/reactivate}. */
        PRODUCT_REACTIVATE
    }

    public enum Status {
        /** En el outbox, esperando respuesta del POS. */
        PENDING,
        /** El POS lo aplicó y la tienda ya tiene su estado. */
        APPLIED,
        /** Chocó con un cambio del POS en el mismo campo: lo resuelve una persona en el panel. */
        CONFLICT,
        /** El POS lo rechazó (SKU tomado, permiso, validación): no se reintenta. */
        REJECTED,
        /** Lo reemplazó otro comando: una fusión automática o la resolución de un conflicto. */
        SUPERSEDED,
        /** Una persona lo descartó: se queda lo del POS. */
        DISCARDED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** El producto del comando; nulo en uno de categoría. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id")
    private Product product;

    /** F4 (S4). La categoría de un {@link Kind#CATEGORY_CREATE}. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private org.uvo.uvostore.entity.catalog.Category category;

    /** V62. La variante de una edición o un ajuste de stock; {@code product} es su producto padre. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "variation_id")
    private org.uvo.uvostore.entity.catalog.ProductVariation variation;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    /** El Producto (o la categoría) del POS; en una creación lo escribe la respuesta. */
    @Column(name = "external_id")
    private Long externalId;

    /** UUID, también {@code Idempotency-Key}. */
    @Column(name = "command_id", nullable = false, length = 64)
    private String commandId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Kind kind = Kind.PRODUCT_EDIT;

    @Column(name = "base_version")
    private Long baseVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "base_values", columnDefinition = "jsonb", nullable = false)
    private Map<String, Object> baseValues;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private Map<String, Object> changes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.PENDING;

    /** Con {@link Status#CONFLICT}: {@code {fields: {campo: {base, mine, theirs}}, version}}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> conflict;

    @Column(columnDefinition = "text")
    private String error;

    @Column(name = "actor_email")
    private String actorEmail;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public boolean isOpen() {
        return status == Status.PENDING || status == Status.CONFLICT || status == Status.REJECTED;
    }
}
