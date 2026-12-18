package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.uvo.uvostore.entity.shipping.DeliveryClosedDate;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface DeliveryClosedDateRepository extends JpaRepository<DeliveryClosedDate, Long> {

    /** Los días cerrados desde {@code from}, en orden. Los pasados no sirven para nada y no se muestran. */
    List<DeliveryClosedDate> findByStoreIdAndClosedOnGreaterThanEqualOrderByClosedOnAsc(Long storeId, LocalDate from);

    boolean existsByStoreIdAndClosedOn(Long storeId, LocalDate closedOn);

    Optional<DeliveryClosedDate> findByIdAndStoreId(Long id, Long storeId);
}
