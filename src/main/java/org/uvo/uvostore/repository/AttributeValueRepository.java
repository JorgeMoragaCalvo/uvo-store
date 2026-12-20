package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.uvo.uvostore.entity.catalog.AttributeValue;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AttributeValueRepository extends JpaRepository<AttributeValue, Long> {

    List<AttributeValue> findByAttributeIdOrderBySortOrderAsc(Long attributeId);
    Optional<AttributeValue> findByAttributeIdAndSlug(Long attributeId, String slug);

    // Etapa 3 por rubro. Con su atributo, que los filtros de la tienda leen de cada valor.
    @Query("select v from AttributeValue v join fetch v.attribute a where v.store.id = :storeId and a.slug in :slugs")
    List<AttributeValue> findByStoreIdAndAttributeSlugs(@Param("storeId") Long storeId,
                                                        @Param("slugs") Collection<String> slugs);

    @Query("select v from AttributeValue v join fetch v.attribute where v.store.id = :storeId and v.id in :ids")
    List<AttributeValue> findWithAttributeByStoreIdAndIds(@Param("storeId") Long storeId,
                                                          @Param("ids") Collection<Long> ids);
}
