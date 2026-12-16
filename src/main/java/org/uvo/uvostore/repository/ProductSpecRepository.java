package org.uvo.uvostore.repository;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.uvo.uvostore.entity.catalog.ProductSpec;

import java.util.List;

@Repository
public interface ProductSpecRepository extends JpaRepository<ProductSpec, Long> {

    /** Los nombres de características que la tienda ya usó, del más usado al menos: los sugiere el formulario. */
    @Query("select s.name from ProductSpec s where s.store.id = :storeId group by s.name order by count(s) desc, s.name")
    List<String> findNamesByStoreId(@Param("storeId") Long storeId, Limit limit);
}
