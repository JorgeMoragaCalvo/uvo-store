package org.uvo.uvostore.service.order;

import java.time.LocalDate;

/** @param deliveryDate V47. Solo las órdenes para entregar o retirar ese día; null, todas. */
public record AdminOrderSearchCriteria(String tab, String search, String paymentStatus, LocalDate deliveryDate) {
}
