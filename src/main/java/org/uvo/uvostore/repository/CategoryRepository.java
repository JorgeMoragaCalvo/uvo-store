package org.uvo.uvostore.repository;

import org.jspecify.annotations.NonNull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.uvo.uvostore.entity.catalog.Category;

import java.util.List;
import java.util.Optional;

@Repository
public interface CategoryRepository extends JpaRepository<Category, Long>, JpaSpecificationExecutor<Category> {

    Optional<Category> findById(Long id);
    List<Category> findByParentIdOrderBySortOrderAsc(Long parentId);

    // Tenant-scoped lookups. PROD-17b: las versiones sin tienda (findBySlug, findByName, existsBySlug,
    // las listas de activas/raíz/destacadas) no tenían llamadores y se quitaron.
    Optional<Category> findByStoreIdAndSlug(Long storeId, String slug);
    List<Category> findByStoreIdAndParentIsNullOrderBySortOrderAsc(Long storeId);
    // V40. El panel lista las vigentes o, con su filtro, las descontinuadas. Reemplazan a findByStoreIdOrderByNameAsc,
    // cuyo único llamador era ese listado.
    List<Category> findByStoreIdAndDiscontinuedAtIsNullOrderByNameAsc(Long storeId);
    List<Category> findByStoreIdAndDiscontinuedAtIsNotNullOrderByNameAsc(Long storeId);
    Optional<Category> findByStoreIdAndName(Long storeId, String name); // PosSyncService::getOrCreateCategory()

    /** Etapa 3 por rubro. El árbol de categorías, sin cargar las entidades. */
    interface CategoryNode {
        Long getId();

        Long getParentId();

        String getSlug();

        boolean getActive();
    }

    @Query("select c.id as id, c.parent.id as parentId, c.slug as slug, c.active as active "
            + "from Category c where c.store.id = :storeId")
    List<CategoryNode> findNodesByStoreId(@Param("storeId") Long storeId);
}
