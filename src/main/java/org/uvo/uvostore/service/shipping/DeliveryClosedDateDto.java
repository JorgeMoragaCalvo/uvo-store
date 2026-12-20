package org.uvo.uvostore.service.shipping;

import java.time.LocalDate;

/** V47. Un día sin entregas ni retiros de la tienda. */
public record DeliveryClosedDateDto(Long id, LocalDate date) {
}
