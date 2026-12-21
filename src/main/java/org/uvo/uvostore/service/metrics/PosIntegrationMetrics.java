package org.uvo.uvostore.service.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.ToDoubleFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.pos.PosCatalogCommand;
import org.uvo.uvostore.repository.PosCatalogCommandRepository;
import org.uvo.uvostore.repository.StoreRepository;

/**
 * F6 (plan §8): lo que la integración v2 con UvoPOS deja esperando a una persona, además de las colas del outbox
 * ({@link OperationalBacklogMetrics}, canal {@code catalog} incluido).
 *
 * <ul>
 *   <li>{@value #CATALOG_COMMANDS} con {@code status=conflict}: cambios del panel que chocaron con uno del POS y esperan
 *       que alguien elija; con {@code status=rejected}, cambios que el POS rechazó y nadie descartó.</li>
 *   <li>{@value #ENTITLEMENT_EXPIRED}: tiendas abiertas cuyo derecho de uso venció sin renovarse (AlfozAPI no responde).
 *       A las 72 h la tienda queda restringida sola (F3); esto avisa antes.</li>
 * </ul>
 *
 * <p>Mismo esquema que {@link OperationalBacklogMetrics}: una foto calculada al leer y guardada
 * {@code app.metrics.backlog-refresh-seconds}; sin foto, {@code NaN}. Sin la tienda como etiqueta.</p>
 */
@Component
public class PosIntegrationMetrics implements MeterBinder {

    private static final Logger log = LoggerFactory.getLogger(PosIntegrationMetrics.class);

    public static final String CATALOG_COMMANDS = "uvostore.pos.catalog.commands";
    public static final String ENTITLEMENT_EXPIRED = "uvostore.stores.entitlement.expired";

    private final PosCatalogCommandRepository commands;
    private final StoreRepository stores;
    private final Duration refreshEvery;
    private final Clock clock;

    private Snapshot snapshot;
    private Instant takenAt;

    @Autowired
    public PosIntegrationMetrics(PosCatalogCommandRepository commands, StoreRepository stores,
                                 @Value("${app.metrics.backlog-refresh-seconds:60}") int refreshSeconds) {
        this(commands, stores, Duration.ofSeconds(refreshSeconds), Clock.systemUTC());
    }

    PosIntegrationMetrics(PosCatalogCommandRepository commands, StoreRepository stores, Duration refreshEvery,
                          Clock clock) {
        this.commands = commands;
        this.stores = stores;
        this.refreshEvery = refreshEvery;
        this.clock = clock;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        gauge(registry, CATALOG_COMMANDS, "conflict", "Cambios del panel al POS en conflicto, esperando a una persona",
                Snapshot::conflicts);
        gauge(registry, CATALOG_COMMANDS, "rejected", "Cambios del panel que el POS rechazó, sin descartar",
                Snapshot::rejected);
        gauge(registry, ENTITLEMENT_EXPIRED, null, "Tiendas abiertas con el derecho de uso vencido sin renovar",
                Snapshot::entitlementExpired);
    }

    private void gauge(MeterRegistry registry, String name, String status, String description,
                       ToDoubleFunction<Snapshot> value) {
        Gauge.Builder<PosIntegrationMetrics> builder = Gauge.builder(name, this, metrics -> {
            Snapshot current = metrics.current();
            return current == null ? Double.NaN : value.applyAsDouble(current);
        }).description(description);
        if (status != null) {
            builder.tag("status", status);
        }
        builder.register(registry);
    }

    synchronized Snapshot current() {
        Instant now = clock.instant();
        if (snapshot == null || !now.isBefore(takenAt.plus(refreshEvery))) {
            try {
                snapshot = new Snapshot(commands.countByStatus(PosCatalogCommand.Status.CONFLICT),
                        commands.countByStatus(PosCatalogCommand.Status.REJECTED), stores.countEntitlementExpired(now));
                takenAt = now;
            } catch (RuntimeException e) {
                log.warn("No se pudieron leer los pendientes de la integración para las métricas: {}", e.getMessage());
            }
        }
        return snapshot;
    }

    record Snapshot(long conflicts, long rejected, long entitlementExpired) {
    }
}
