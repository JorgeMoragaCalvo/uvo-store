package org.uvo.uvostore.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * El trabajo encolado con {@link ReleasingJpaTransactionManager#runAfterConnectionRelease} corre una vez, en el mismo
 * hilo, cuando ya no queda ninguna transacción física abierta: no al cerrar una {@code REQUIRES_NEW} anidada, sí tras
 * un rollback, y fuera de toda transacción (con lo que puede abrir la suya).
 */
@SpringBootTest
class ReleasingJpaTransactionManagerTest {

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    @DisplayName("Boot usa este gestor como el transactionManager de la aplicación")
    void theApplicationUsesIt() {
        assertThat(transactionManager).isInstanceOf(ReleasingJpaTransactionManager.class);
    }

    @Test
    @DisplayName("Sin transacción abierta no encola: quien llama lo corre él mismo")
    void outsideATransactionItDoesNotQueue() {
        assertThat(ReleasingJpaTransactionManager.runAfterConnectionRelease(() -> { })).isFalse();
    }

    @Test
    @DisplayName("Lo encolado en una REQUIRES_NEW anidada espera a la transacción externa y corre fuera de ella")
    void queuedWorkWaitsForTheOutermostTransaction() {
        List<String> events = new ArrayList<>();
        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        TransactionTemplate inner = new TransactionTemplate(transactionManager);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        outer.executeWithoutResult(o -> {
            inner.executeWithoutResult(i -> assertThat(ReleasingJpaTransactionManager.runAfterConnectionRelease(
                    () -> events.add("trabajo, transacción activa=" + TransactionSynchronizationManager.isActualTransactionActive())))
                    .isTrue());
            events.add("fin de la externa");
        });

        assertThat(events).containsExactly("fin de la externa", "trabajo, transacción activa=false");
    }

    @Test
    @DisplayName("Tras un rollback también corre, y un trabajo puede abrir su propia transacción")
    void afterARollbackItStillRunsAndMayOpenItsOwnTransaction() {
        List<String> events = new ArrayList<>();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            ReleasingJpaTransactionManager.runAfterConnectionRelease(() -> tx.executeWithoutResult(s -> {
                events.add("propia transacción activa=" + TransactionSynchronizationManager.isActualTransactionActive());
                ReleasingJpaTransactionManager.runAfterConnectionRelease(() -> events.add("encolado por el trabajo"));
            }));
            throw new IllegalStateException("rollback");
        })).hasMessage("rollback");

        assertThat(events).containsExactly("propia transacción activa=true", "encolado por el trabajo");
        assertThat(ReleasingJpaTransactionManager.runAfterConnectionRelease(() -> { }))
                .as("el hilo queda limpio").isFalse();
    }
}
