package org.uvo.uvostore.service.shipping;

import java.util.List;
import java.util.Map;

// `credentialsSet` is redacted on the way out (values replaced with a boolean "is it set" instead
// of the real secret), same pattern as PaymentGatewayConfigDto.
//
// V47: el calendario de entrega. Los días de la semana como MONDAY…SUNDAY y la hora de corte como HH:MM (null sin ella).
public record ShippingMethodDto(
        Long id, String name, String code, String description, String type, boolean hasApiIntegration,
        String carrier, Map<String, Boolean> credentialsSet,
        Integer minDeliveryDays, Integer maxDeliveryDays, boolean active, int sortOrder, int ratesCount,
        boolean deliveryDateEnabled, List<String> deliveryWeekdays, int deliveryLeadDays, String deliveryCutoffTime,
        int deliveryWindowDays
) {
}
