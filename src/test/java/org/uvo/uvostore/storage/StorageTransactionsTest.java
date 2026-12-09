package org.uvo.uvostore.storage;

import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.uvo.uvostore.service.catalog.StorageTransactions;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * STORAGE-01. Las reglas que atan un archivo a la transacción de su fila, sin Spring ni base de datos: la
 * sincronización se abre y se cierra a mano, que es exactamente lo que hace el gestor de transacciones.
 *
 * <p>Los tests de integración ({@code AdminProductImageTest}, {@code CatalogDiscontinueTest}) revierten siempre su
 * transacción, así que desde ahí solo se ve la mitad de "revertir conserva el archivo". La mitad del commit se prueba
 * aquí.
 */
class StorageTransactionsTest {

    private final List<String> removed = new ArrayList<>();
    private final Consumer<String> remover = removed::add;

    @AfterEach
    void closeSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("Sin transacción, borrar es inmediato y sus errores se propagan")
    void deleteWithoutATransactionIsImmediate() {
        StorageTransactions.deleteAfterCommit("products/1/a.png", remover);
        assertThat(removed).containsExactly("products/1/a.png");

        assertThatThrownBy(() -> StorageTransactions.deleteAfterCommit("products/1/b.png", key -> {
            throw new IllegalStateException("S3 caído");
        })).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Dentro de una transacción, el archivo se borra recién con el commit")
    void deleteInsideATransactionWaitsForTheCommit() {
        TransactionSynchronizationManager.initSynchronization();

        StorageTransactions.deleteAfterCommit("products/1/a.png", remover);
        assertThat(removed).as("todavía nada: la fila puede volver si se revierte").isEmpty();

        commit();
        assertThat(removed).containsExactly("products/1/a.png");
    }

    @Test
    @DisplayName("Si la transacción se revierte, el archivo de la fila que sobrevive no se borra")
    void deleteIsDroppedWhenTheTransactionRollsBack() {
        TransactionSynchronizationManager.initSynchronization();

        StorageTransactions.deleteAfterCommit("products/1/a.png", remover);
        rollback();

        assertThat(removed).isEmpty();
    }

    @Test
    @DisplayName("Una subida revertida se borra; una confirmada se queda")
    void uploadIsCompensatedOnlyOnRollback() {
        TransactionSynchronizationManager.initSynchronization();
        StorageTransactions.discardOnRollback("products/1/kept.png", remover);
        commit();
        assertThat(removed).isEmpty();
        TransactionSynchronizationManager.clearSynchronization();

        TransactionSynchronizationManager.initSynchronization();
        StorageTransactions.discardOnRollback("products/1/orphan.png", remover);
        rollback();
        assertThat(removed).containsExactly("products/1/orphan.png");
    }

    @Test
    @DisplayName("Con un resultado desconocido no se borra nada: un huérfano es mejor que una fila sin imagen")
    void unknownOutcomeTouchesNothing() {
        TransactionSynchronizationManager.initSynchronization();
        StorageTransactions.discardOnRollback("products/1/a.png", remover);

        TransactionSynchronizationUtils.invokeAfterCompletion(
                TransactionSynchronizationManager.getSynchronizations(), TransactionSynchronization.STATUS_UNKNOWN);

        assertThat(removed).isEmpty();
    }

    @Test
    @DisplayName("Sin transacción, una subida no registra nada")
    void uploadWithoutATransactionRegistersNothing() {
        assertThatCode(() -> StorageTransactions.discardOnRollback("products/1/a.png", remover))
                .doesNotThrowAnyException();
        assertThat(removed).isEmpty();
    }

    @Test
    @DisplayName("Un fallo al limpiar después del commit no lanza: queda en el log y en la métrica")
    void cleanupFailureAfterCommitIsSwallowedAndCounted() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Metrics.addRegistry(registry);
        try {
            TransactionSynchronizationManager.initSynchronization();
            StorageTransactions.deleteAfterCommit("products/1/a.png", key -> {
                throw new IllegalStateException("AccessDenied");
            });

            assertThatCode(this::commit).doesNotThrowAnyException();
            assertThat(registry.counter(StorageTransactions.CLEANUP_FAILURES, "operation", "delete").count())
                    .isEqualTo(1.0);
        } finally {
            Metrics.removeRegistry(registry);
        }
    }

    @Test
    @DisplayName("Una clave nula o vacía no hace nada")
    void blankKeysAreIgnored() {
        StorageTransactions.deleteAfterCommit(null, remover);
        StorageTransactions.deleteAfterCommit("  ", remover);
        TransactionSynchronizationManager.initSynchronization();
        StorageTransactions.discardOnRollback(null, remover);
        rollback();

        assertThat(removed).isEmpty();
    }

    private void commit() {
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationUtils.invokeAfterCommit(synchronizations);
        TransactionSynchronizationUtils.invokeAfterCompletion(synchronizations, TransactionSynchronization.STATUS_COMMITTED);
    }

    private void rollback() {
        TransactionSynchronizationUtils.invokeAfterCompletion(
                TransactionSynchronizationManager.getSynchronizations(), TransactionSynchronization.STATUS_ROLLED_BACK);
    }
}
