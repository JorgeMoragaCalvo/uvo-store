package org.uvo.uvostore.service.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.uvo.uvostore.entity.pos.PosCatalogCommand;
import org.uvo.uvostore.repository.PosCatalogCommandRepository;
import org.uvo.uvostore.repository.StoreRepository;

/** F6: las métricas de lo que la integración v2 deja esperando a una persona. */
class PosIntegrationMetricsTest {

    @Test
    void gaugesReadOneSnapshotAndNaNWithoutOne() {
        PosCatalogCommandRepository commands = mock(PosCatalogCommandRepository.class);
        StoreRepository stores = mock(StoreRepository.class);
        when(commands.countByStatus(PosCatalogCommand.Status.CONFLICT)).thenReturn(2L);
        when(commands.countByStatus(PosCatalogCommand.Status.REJECTED)).thenReturn(1L);
        when(stores.countEntitlementExpired(any())).thenReturn(3L);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        new PosIntegrationMetrics(commands, stores, Duration.ofSeconds(60),
                Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC)).bindTo(registry);

        assertThat(registry.get(PosIntegrationMetrics.CATALOG_COMMANDS).tag("status", "conflict").gauge().value())
                .isEqualTo(2);
        assertThat(registry.get(PosIntegrationMetrics.CATALOG_COMMANDS).tag("status", "rejected").gauge().value())
                .isEqualTo(1);
        assertThat(registry.get(PosIntegrationMetrics.ENTITLEMENT_EXPIRED).gauge().value()).isEqualTo(3);
        // Una sola foto para las tres lecturas.
        verify(stores, times(1)).countEntitlementExpired(any());

        PosCatalogCommandRepository caida = mock(PosCatalogCommandRepository.class);
        when(caida.countByStatus(any())).thenThrow(new IllegalStateException("sin base"));
        SimpleMeterRegistry otra = new SimpleMeterRegistry();
        new PosIntegrationMetrics(caida, stores, Duration.ofSeconds(60), Clock.systemUTC()).bindTo(otra);
        assertThat(otra.get(PosIntegrationMetrics.ENTITLEMENT_EXPIRED).gauge().value()).isNaN();
    }
}
