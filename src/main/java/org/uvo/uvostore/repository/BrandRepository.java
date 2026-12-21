package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.uvo.uvostore.entity.catalog.Brand;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface BrandRepository extends JpaRepository<Brand, Long> {

    List<Brand> findByStoreIdOrderByNameAsc(Long storeId);

    Optional<Brand> findByStoreIdAndSlug(Long storeId, String slug);

    List<Brand> findByStoreIdAndSlugIn(Long storeId, Collection<String> slugs);
}
