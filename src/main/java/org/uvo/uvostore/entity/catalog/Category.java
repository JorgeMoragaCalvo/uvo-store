package org.uvo.uvostore.entity.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.annotations.UpdateTimestamp;
import org.uvo.uvostore.entity.tenant.Store;

@Entity
@Table(name = "categories")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Category {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String slug;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "store_id")
    private Store store;

    @Column(columnDefinition = "text")
    private String description;

    private String image;

    private String icon;

    // V44. La guía de tallas propia, o null. Las que no tienen usan la de su categoría padre (SizeGuides).
    @Column(name = "size_guide_image")
    private String sizeGuideImage;

    // Acompaña a la imagen: sin ella no hay texto (lo exige el CHECK).
    @Column(name = "size_guide_text")
    private String sizeGuideText;

    @Column(nullable = false)
    @Builder.Default
    private boolean active = true;

    // V40. Igual que Product.discontinuedAt: implica active = false. Ver CategoryServiceImpl.deleteCategory.
    @Column(name = "discontinued_at")
    private Instant discontinuedAt;

    @Column(name = "is_featured", nullable = false)
    @Builder.Default
    private boolean isFeatured = false;

    @Column(name = "sort_order", nullable = false)
    @Builder.Default
    private int sortOrder = 0;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Category parent;

    @OneToMany(mappedBy = "parent")
    @OrderBy("sortOrder ASC")
    @Builder.Default
    private List<Category> children = new ArrayList<>();

    @OneToMany(mappedBy = "category")
    @Builder.Default
    private List<Product> products = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    public boolean isDiscontinued() {
        return discontinuedAt != null;
    }

    /** V40. Descontinuar también desactiva: así lo exige el CHECK, y es lo que la oculta en la tienda. */
    public void discontinue(Instant now) {
        this.discontinuedAt = now;
        this.active = false;
    }

    /** Vuelve inactiva: el comerciante la revisa y la activa él. */
    public void restore() {
        this.discontinuedAt = null;
    }
}
