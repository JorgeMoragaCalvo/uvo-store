package org.uvo.uvostore.repository;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.uvo.uvostore.entity.catalog.ProductSpec;

import java.util.Collection;
import java.util.List;

@Repository
public interface ProductSpecRepository extends JpaRepository<ProductSpec, Long> {

    /** Los nombres de características que la tienda ya usó, del más usado al menos: los sugiere el formulario. */
    @Query("select s.name from ProductSpec s where s.store.id = :storeId group by s.name order by count(s) desc, s.name")
    List<String> findNamesByStoreId(@Param("storeId") Long storeId, Limit limit);

    /** Etapa 3 por rubro. Una característica usada en la tienda: cuántos productos la tienen y con cuántos valores. */
    interface SpecUsage {
        String getNameKey();

        /** La forma de escribirla más usada. */
        String getName();

        long getProducts();

        /** Solo los que sirven de opción: un valor largo no tiene clave y no cuenta. */
        long getFilterableValues();
    }

    // Sin los descontinuados, que ya no están en la lista de productos del panel (V40).
    @Query("select s.nameKey as nameKey, mode() within group (order by s.name) as name, "
            + "count(distinct s.product.id) as products, count(distinct s.valueKey) as filterableValues "
            + "from ProductSpec s where s.store.id = :storeId and s.nameKey is not null "
            + "and s.product.discontinuedAt is null group by s.nameKey")
    List<SpecUsage> findUsageByStoreId(@Param("storeId") Long storeId);

    /** Etapa 3 por rubro. Cómo se lee una opción que ya no tiene productos a la vista, para poder quitarla del filtro. */
    interface SpecLabel {
        String getNameKey();

        String getName();

        String getValueKey();

        String getValue();
    }

    @Query("select s.nameKey as nameKey, mode() within group (order by s.name) as name, s.valueKey as valueKey, "
            + "mode() within group (order by s.value) as value from ProductSpec s "
            + "where s.store.id = :storeId and s.nameKey = :nameKey and s.valueKey in :valueKeys "
            + "group by s.nameKey, s.valueKey")
    List<SpecLabel> findLabels(@Param("storeId") Long storeId, @Param("nameKey") String nameKey,
                               @Param("valueKeys") Collection<String> valueKeys);
}
