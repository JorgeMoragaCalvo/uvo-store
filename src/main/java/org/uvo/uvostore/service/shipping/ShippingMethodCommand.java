package org.uvo.uvostore.service.shipping;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

/**
 * Los campos del calendario de entrega (V47) que llegan null no cambian.
 *
 * @param deliveryCutoffTime null: no cambia; vacío: sin hora de corte.
 */
public record ShippingMethodCommand(
        String name, String code, String description, String type, boolean hasApiIntegration, String carrier,
        Integer minDeliveryDays, Integer maxDeliveryDays, boolean active, int sortOrder,
        Boolean deliveryDateEnabled, List<DayOfWeek> deliveryWeekdays, Integer deliveryLeadDays,
        Optional<LocalTime> deliveryCutoffTime, Integer deliveryWindowDays
) {
}
