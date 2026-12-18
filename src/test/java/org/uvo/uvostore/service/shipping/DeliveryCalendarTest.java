package org.uvo.uvostore.service.shipping;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.uvo.uvostore.entity.shipping.ShippingMethod;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** V47. Qué días se ofrecen, con un reloj fijo: el viernes 12 de febrero de 2027 en Santiago. */
class DeliveryCalendarTest {

    private static final ZoneId SANTIAGO = ZoneId.of("America/Santiago");
    private static final LocalDate FRIDAY = LocalDate.of(2027, 2, 12);

    @Test
    @DisplayName("Desde mañana y hasta 7 días adelante, de lunes a sábado: el domingo no está")
    void weekdaysLeadAndWindow() {
        assertThat(DeliveryCalendar.offered(method(1, 7, null), Set.of(), at(10, 0)))
                .containsExactly(day(13), day(15), day(16), day(17), day(18), day(19));
    }

    @Test
    @DisplayName("Con 0 días de preparación se puede elegir hoy")
    void noLeadOffersToday() {
        assertThat(DeliveryCalendar.offered(method(0, 2, null), Set.of(), at(10, 0)))
                .containsExactly(day(12), day(13));
    }

    @Test
    @DisplayName("Desde la hora de corte, hoy ya no cuenta: el sábado deja de ofrecerse y el primero es el lunes")
    void theCutoffAddsADay() {
        ShippingMethod method = method(1, 7, LocalTime.of(14, 0));

        assertThat(DeliveryCalendar.offered(method, Set.of(), at(13, 59)).getFirst()).isEqualTo(day(13));
        assertThat(DeliveryCalendar.offered(method, Set.of(), at(14, 0)).getFirst()).isEqualTo(day(15));
    }

    @Test
    @DisplayName("Un día cerrado de la tienda no se ofrece")
    void closedDaysAreSkipped() {
        assertThat(DeliveryCalendar.offered(method(1, 7, null), Set.of(day(15), day(16)), at(10, 0)))
                .containsExactly(day(13), day(17), day(18), day(19));
    }

    @Test
    @DisplayName("Si la hora de corte deja el primer día después del último, no queda ninguno")
    void nothingLeft() {
        assertThat(DeliveryCalendar.offered(method(1, 1, LocalTime.of(12, 0)), Set.of(), at(18, 0))).isEmpty();
    }

    @Test
    @DisplayName("Los días de la semana van y vuelven de los bits, de lunes a domingo")
    void weekdayBits() {
        assertThat(DeliveryCalendar.mask(List.of(DayOfWeek.SUNDAY, DayOfWeek.MONDAY))).isEqualTo(65);
        assertThat(DeliveryCalendar.days(65)).containsExactly(DayOfWeek.MONDAY, DayOfWeek.SUNDAY);
        assertThat(DeliveryCalendar.days(DeliveryCalendar.MONDAY_TO_SATURDAY)).hasSize(6).doesNotContain(DayOfWeek.SUNDAY);
        assertThat(DeliveryCalendar.works(DeliveryCalendar.MONDAY_TO_SATURDAY, DayOfWeek.SATURDAY)).isTrue();
    }

    private static ShippingMethod method(int leadDays, int windowDays, LocalTime cutoff) {
        ShippingMethod method = new ShippingMethod();
        method.setDeliveryDateEnabled(true);
        method.setDeliveryWeekdays(DeliveryCalendar.MONDAY_TO_SATURDAY);
        method.setDeliveryLeadDays(leadDays);
        method.setDeliveryWindowDays(windowDays);
        method.setDeliveryCutoffTime(cutoff);
        return method;
    }

    private static ZonedDateTime at(int hour, int minute) {
        return FRIDAY.atTime(hour, minute).atZone(SANTIAGO);
    }

    private static LocalDate day(int dayOfMonth) {
        return LocalDate.of(2027, 2, dayOfMonth);
    }
}
