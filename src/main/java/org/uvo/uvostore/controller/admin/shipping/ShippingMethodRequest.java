package org.uvo.uvostore.controller.admin.shipping;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * Los campos del calendario de entrega (V47) que no vienen no cambian: un cliente que no los conoce no borra nada.
 *
 * @param deliveryDateEnabled el comprador elige el día de entrega o de retiro. Un método nuevo sin él no lo pide.
 * @param deliveryWeekdays los días de la semana en que entrega, como {@code MONDAY}…{@code SUNDAY}.
 * @param deliveryLeadDays días corridos de preparación.
 * @param deliveryCutoffTime {@code HH:MM}; desde esa hora, hoy ya no cuenta. Vacío: sin hora de corte.
 * @param deliveryWindowDays hasta cuántos días adelante se puede elegir.
 */
public record ShippingMethodRequest(
        @NotBlank String name,
        @NotBlank String code,
        String description,
        @NotBlank String type,
        boolean hasApiIntegration,
        String carrier,
        Integer minDeliveryDays,
        Integer maxDeliveryDays,
        boolean active,
        int sortOrder,
        Boolean deliveryDateEnabled,
        List<String> deliveryWeekdays,
        Integer deliveryLeadDays,
        String deliveryCutoffTime,
        Integer deliveryWindowDays
) {
}
