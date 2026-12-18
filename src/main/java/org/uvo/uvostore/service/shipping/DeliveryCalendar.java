package org.uvo.uvostore.service.shipping;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.shipping.DeliveryClosedDate;
import org.uvo.uvostore.entity.shipping.ShippingMethod;
import org.uvo.uvostore.repository.DeliveryClosedDateRepository;
import org.uvo.uvostore.repository.ShippingMethodRepository;
import org.uvo.uvostore.service.report.ReportZone;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Los días que el comprador puede elegir para recibir o retirar su pedido (V47).
 *
 * <p>Salen del calendario del método (los días de la semana en que trabaja, la preparación, la hora de corte y hasta cuántos
 * días adelante) y de los días cerrados de la tienda, que valen para todos sus métodos. «Hoy» es el de la zona horaria de la
 * plataforma ({@link ReportZone}): en UTC, una compra de las 22:00 en Chile ya sería del día siguiente.
 */
@Component
public class DeliveryCalendar {

    /** Lunes a sábado: lo que trae un método nuevo. */
    public static final int MONDAY_TO_SATURDAY = 63;

    private final DeliveryClosedDateRepository closedDateRepository;
    private final ShippingMethodRepository shippingMethodRepository;
    private final Clock clock;

    @Autowired
    public DeliveryCalendar(DeliveryClosedDateRepository closedDateRepository,
                            ShippingMethodRepository shippingMethodRepository, ReportZone zone) {
        this(closedDateRepository, shippingMethodRepository, Clock.system(zone.zone()));
    }

    DeliveryCalendar(DeliveryClosedDateRepository closedDateRepository, ShippingMethodRepository shippingMethodRepository,
                     Clock clock) {
        this.closedDateRepository = closedDateRepository;
        this.shippingMethodRepository = shippingMethodRepository;
        this.clock = clock;
    }

    /** Hoy, en la zona horaria de la plataforma. */
    public LocalDate today() {
        return LocalDate.now(clock);
    }

    /**
     * Los días que se ofrecen en cada uno de estos métodos de la tienda. Solo aparecen los que piden el día: los demás, y los de
     * otra tienda, no están en el mapa.
     */
    public Map<Long, List<LocalDate>> offeredByMethod(Long storeId, Collection<Long> methodIds) {
        List<ShippingMethod> asking = shippingMethodRepository.findAllById(methodIds).stream()
                .filter(method -> method.getStore().getId().equals(storeId))
                .filter(ShippingMethod::isDeliveryDateEnabled)
                .toList();
        if (asking.isEmpty()) {
            return Map.of();
        }
        ZonedDateTime now = ZonedDateTime.now(clock);
        Set<LocalDate> closed = closedDays(storeId, now.toLocalDate());
        Map<Long, List<LocalDate>> offered = new HashMap<>();
        for (ShippingMethod method : asking) {
            offered.put(method.getId(), offered(method, closed, now));
        }
        return offered;
    }

    /** Los días que se ofrecen en este método, o null si no pide el día. */
    public List<LocalDate> offered(ShippingMethod method) {
        if (!method.isDeliveryDateEnabled()) {
            return null;
        }
        ZonedDateTime now = ZonedDateTime.now(clock);
        return offered(method, closedDays(method.getStore().getId(), now.toLocalDate()), now);
    }

    private Set<LocalDate> closedDays(Long storeId, LocalDate from) {
        return closedDateRepository.findByStoreIdAndClosedOnGreaterThanEqualOrderByClosedOnAsc(storeId, from).stream()
                .map(DeliveryClosedDate::getClosedOn)
                .collect(Collectors.toSet());
    }

    /**
     * Desde hoy más los días de preparación (uno más si ya pasó la hora de corte) hasta hoy más los días adelante, solo los días
     * de la semana en que trabaja el método y sin los cerrados. Puede quedar vacía: entonces nadie puede elegir ese método.
     */
    static List<LocalDate> offered(ShippingMethod method, Set<LocalDate> closed, ZonedDateTime now) {
        LocalDate today = now.toLocalDate();
        int lead = method.getDeliveryLeadDays();
        if (method.getDeliveryCutoffTime() != null && !now.toLocalTime().isBefore(method.getDeliveryCutoffTime())) {
            lead++;
        }
        LocalDate last = today.plusDays(method.getDeliveryWindowDays());
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate day = today.plusDays(lead); !day.isAfter(last); day = day.plusDays(1)) {
            if (works(method.getDeliveryWeekdays(), day.getDayOfWeek()) && !closed.contains(day)) {
                days.add(day);
            }
        }
        return days;
    }

    // --- los días de la semana, como bits de lunes (1) a domingo (64) --------------------------------

    public static boolean works(int weekdays, DayOfWeek day) {
        return (weekdays & bit(day)) != 0;
    }

    public static int mask(Collection<DayOfWeek> days) {
        int mask = 0;
        for (DayOfWeek day : days) {
            mask |= bit(day);
        }
        return mask;
    }

    /** De lunes a domingo, en ese orden. */
    public static List<DayOfWeek> days(int weekdays) {
        List<DayOfWeek> days = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            if (works(weekdays, day)) {
                days.add(day);
            }
        }
        return days;
    }

    private static int bit(DayOfWeek day) {
        return 1 << (day.getValue() - 1);
    }
}
