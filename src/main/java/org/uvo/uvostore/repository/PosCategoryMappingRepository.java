package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.uvo.uvostore.entity.pos.PosCategoryMapping;

import java.util.Optional;

public interface PosCategoryMappingRepository extends JpaRepository<PosCategoryMapping, Long> {

    Optional<PosCategoryMapping> findByCompanyIdAndExternalId(Long companyId, Long externalId);

    /** F4 (S4). El par en el POS de una categoría de la tienda, para la empresa de la conexión. */
    Optional<PosCategoryMapping> findByCompanyIdAndCategoryId(Long companyId, Long categoryId);
}
