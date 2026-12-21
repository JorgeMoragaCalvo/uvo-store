package org.uvo.uvostore.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.uvo.uvostore.entity.catalog.Product;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {

    List<Product> findByCategoryId(Long categoryId);

    /** Productos asignados directamente a una categoría (una categoría padre no suma los de sus hijas). */
    interface CategoryProductCount {
        Long getCategoryId();

        long getTotal();
    }

    // La cantidad de productos de cada categoría de la tienda, en una sola consulta. Reemplaza al contador
    // categories.products_count, que nadie mantenía (V39). activeOnly: el panel cuenta todos menos los
    // descontinuados (V40), que ya no están en su lista; la API pública, solo los visibles.
    @Query("select p.category.id as categoryId, count(p) as total from Product p "
            + "where p.store.id = :storeId and p.category is not null and p.discontinuedAt is null "
            + "and (:activeOnly = false or p.active = true) "
            + "group by p.category.id")
    List<CategoryProductCount> countByCategory(@Param("storeId") Long storeId, @Param("activeOnly") boolean activeOnly);

    /** V41. Cuántos productos tiene una marca, contando los descontinuados. */
    interface BrandProductCount {
        Long getBrandId();

        long getTotal();
    }

    @Query("select p.brand.id as brandId, count(p) as total from Product p "
            + "where p.store.id = :storeId and p.brand is not null group by p.brand.id")
    List<BrandProductCount> countByBrand(@Param("storeId") Long storeId);

    long countByBrandId(Long brandId);
    long countByBrandIdAndDiscontinuedAtIsNotNull(Long brandId);

    // Tenant-scoped lookups — the storefront and admin panel always operate within one store.
    // PROD-17b: las versiones sin tienda (findBySlug, findBySku, existsBySku, findByActive…,
    // findByProductType, findByIsNew/IsOnSale…, findByPosProductId y search) no tenían llamadores y se
    // quitaron. Slug y SKU son únicos POR TIENDA: findBySlug/findBySku podían devolver varias filas, y
    // search buscaba en el catálogo de todas. Cuando POS-3 necesite buscar por posProductId, tiene que
    // nacer con storeId (el id del POS es de una empresa, no global).
    Optional<Product> findByStoreIdAndSlug(Long storeId, String slug);

    // POS-6. Para que la carga del catálogo desde el POS no choque con UNIQUE(store_id, slug) ni con
    // UNIQUE(store_id, sku): un slug libre al crear o renombrar (sin contar el propio producto), y un SKU
    // repetido como 400 en vez de un 500 por la restricción.
    boolean existsByStoreIdAndSlug(Long storeId, String slug);
    boolean existsByStoreIdAndSlugAndIdNot(Long storeId, String slug, Long id);
    boolean existsByStoreIdAndSku(Long storeId, String sku);
    // V40. Para decir en un 400 qué producto usa el SKU (y si está descontinuado), en vez del 500 de la UNIQUE.
    Optional<Product> findByStoreIdAndSku(Long storeId, String sku);

    List<Product> findByStoreIdAndCategoryId(Long storeId, Long categoryId);
    List<Product> findByStoreIdAndIsFeaturedTrueAndActiveTrue(Long storeId);

    // C5: the `AND p.stock >= :quantity` is the lock. Reading the stock, comparing it in Java and
    // saving the entity lets two concurrent payments for the last unit both succeed; this pushes
    // the check into the same statement as the write, so the database serialises them. A return
    // value of 0 means the stock wasn't there — the only trustworthy signal, since the entity's
    // in-memory value says nothing about what other transactions did.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Product p SET p.stock = p.stock - :quantity WHERE p.id = :id AND p.stock >= :quantity")
    int decrementStock(@Param("id") Long id, @Param("quantity") int quantity);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Product p SET p.stock = p.stock + :quantity WHERE p.id = :id")
    int restoreStock(@Param("id") Long id, @Param("quantity") int quantity);

    /**
     * F13. El stock que manda el POS, aplicado <b>solo si nadie lo ha movido</b> desde que el POS lo leyó.
     *
     * <p>El webhook de stock hacía {@code setStock(valorAbsoluto)} + {@code save}: si el POS leía 5,
     * entraba una venta que dejaba 4 y luego llegaba el absoluto 5, el stock volvía a 5 y se podía vender
     * otra vez algo que ya no estaba. La venta sí usa un UPDATE condicional; esto no, así que la carrera
     * la perdía siempre el descuento.
     *
     * <p>La condición es el {@code oldStock} que el POS declara haber visto, y va <b>dentro</b> de la
     * sentencia por el mismo motivo que en {@code decrementStock}: comparar en Java y guardar después no
     * serializa nada. Un retorno de 0 significa "alguien lo movió mientras" — y entonces no se pisa, se
     * informa. Es también lo que descarta un evento viejo reenviado.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Product p SET p.stock = :newStock WHERE p.id = :id AND p.stock = :expectedStock")
    int setStockIfUnchanged(@Param("id") Long id, @Param("expectedStock") int expectedStock,
                            @Param("newStock") int newStock);

    // Stock-only version of ProductVariationServiceImpl.recalculateParentAggregate, for the payment
    // listener. That one also recomputes minPrice and needs TenantContext, neither of which belongs
    // in an AFTER_COMMIT listener — and a stock decrement can't change a variation's price anyway.
    // Etapa 1 por rubro: solo las variantes activas, como las otras dos. Sin el filtro, cada venta volvía a sumar el
    // stock de las desactivadas.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Product p
        SET p.stock = (SELECT COALESCE(SUM(v.stock), 0) FROM ProductVariation v
                       WHERE v.product.id = p.id AND v.active = true)
        WHERE p.id = :id
        """)
    int recalculateStockFromVariations(@Param("id") Long id);

    /**
     * POS-3. El producto con su fila bloqueada hasta el final de la transacción, para {@code PosCatalogWriter}.
     *
     * <p>Devuelve la instancia que ya estuviera en la sesión <b>sin refrescarla</b> (la trampa de PROD-13b), así
     * que quien la usa la refresca con el cerrojo ya tomado.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Product p where p.id = :id")
    Optional<Product> findByIdForUpdate(@Param("id") Long id);
}
