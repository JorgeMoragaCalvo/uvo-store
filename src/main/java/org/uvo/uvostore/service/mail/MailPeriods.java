package org.uvo.uvostore.service.mail;

import org.springframework.stereotype.Component;
import org.uvo.uvostore.service.report.ReportZone;

import java.time.Instant;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;

/** V56. La cuota es por mes calendario de Chile (la zona de los informes, {@link ReportZone}). */
@Component
public class MailPeriods {

    private static final DateTimeFormatter KEY = DateTimeFormatter.ofPattern("yyyy-MM");

    private final ReportZone zone;

    public MailPeriods(ReportZone zone) {
        this.zone = zone;
    }

    public YearMonth monthOf(Instant instant) {
        return YearMonth.from(instant.atZone(zone.zone()));
    }

    public String key(YearMonth month) {
        return month.format(KEY);
    }

    public String keyOf(Instant instant) {
        return key(monthOf(instant));
    }

    public Instant start(YearMonth month) {
        return month.atDay(1).atStartOfDay(zone.zone()).toInstant();
    }

    /** El comienzo del mes siguiente al de {@code instant}: hasta ahí sigue vigente una suscripción cancelada. */
    public Instant startOfNextMonth(Instant instant) {
        return start(monthOf(instant).plusMonths(1));
    }

    public YearMonth parse(String key) {
        return YearMonth.parse(key, KEY);
    }
}
