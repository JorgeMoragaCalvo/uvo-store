package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.uvo.uvostore.entity.order.OrderReversal;

import java.math.BigDecimal;
import java.util.List;

/** S7. Las reversas de una orden (V46). Todo por el id de la orden, que ya está dentro de una tienda. */
public interface OrderReversalRepository extends JpaRepository<OrderReversal, Long> {

    List<OrderReversal> findByOrderIdOrderBySeqAsc(Long orderId);

    @Query("select coalesce(max(r.seq), 0) from OrderReversal r where r.order.id = :orderId")
    int maxSeq(@Param("orderId") Long orderId);

    @Query("select coalesce(sum(r.shippingAmount), 0) from OrderReversal r where r.order.id = :orderId")
    BigDecimal shippingReversed(@Param("orderId") Long orderId);

    /** Unidades y monto ya devueltos de cada línea de la orden: {@code [order_item_id, unidades, monto]}. */
    @Query("""
            select l.orderItem.id, sum(l.quantity), sum(l.amount) from OrderReversalLine l
            where l.reversal.order.id = :orderId
            group by l.orderItem.id
            """)
    List<Object[]> reversedByItem(@Param("orderId") Long orderId);
}
