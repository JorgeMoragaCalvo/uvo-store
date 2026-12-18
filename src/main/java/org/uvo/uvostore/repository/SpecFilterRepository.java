package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.uvo.uvostore.entity.catalog.SpecFilter;

import java.util.List;

@Repository
public interface SpecFilterRepository extends JpaRepository<SpecFilter, Long> {

    List<SpecFilter> findByStoreIdOrderBySortOrderAsc(Long storeId);
}
