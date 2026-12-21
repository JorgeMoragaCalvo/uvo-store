package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.uvo.uvostore.entity.mail.StoreMailSubscription;

import java.time.Instant;
import java.util.List;

/** V56. */
public interface StoreMailSubscriptionRepository extends JpaRepository<StoreMailSubscription, Long> {

    /** La última contratada primero: es la que manda si hay una cancelada aún vigente y otra activa. */
    List<StoreMailSubscription> findByStoreIdOrderByStartedAtDescIdDesc(Long storeId);

    /** Para cobrar: las que estuvieron vigentes en algún momento de [from, to), de todas las tiendas. */
    @Query("""
            SELECT s FROM StoreMailSubscription s
            WHERE s.startedAt < :to AND (s.endsAt IS NULL OR s.endsAt > :from)
            ORDER BY s.storeId, s.startedAt
            """)
    List<StoreMailSubscription> findOverlapping(@Param("from") Instant from, @Param("to") Instant to);
}
