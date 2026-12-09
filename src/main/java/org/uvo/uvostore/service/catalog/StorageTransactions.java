package org.uvo.uvostore.service.catalog;

import io.micrometer.core.instrument.Metrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.function.Consumer;

/**
 * STORAGE-01. Ata la vida de un archivo subido a la transacción que guarda la fila que lo referencia.
 *
 * <p>Un archivo (en disco o en S3) no participa de la transacción de la base de datos, y hasta ahora los dos
 * drivers lo ignoraban, con dos efectos:
 * <ul>
 *   <li><b>Borrar perdía datos.</b> Los servicios borran el archivo y después la fila
 *       ({@code ProductServiceImpl.deleteProduct}, {@code ProductImageServiceImpl.delete}, los banners). Si la
 *       transacción se revertía después del borrado (una FK, un error de validación, un fallo de la base), la fila
 *       volvía y su imagen ya no existía: imagen rota sin forma de recuperarla. Y si el borrado en S3 fallaba (red,
 *       permisos), arrastraba consigo una operación de negocio que no tenía por qué fallar.</li>
 *   <li><b>Subir dejaba huérfanos.</b> Si la transacción se revertía después de subir, el objeto quedaba en el
 *       bucket sin que nada lo referenciara: costo de almacenamiento para siempre y nada que lo limpie.</li>
 * </ul>
 *
 * <p>Las reglas, iguales para los dos drivers:
 * <ul>
 *   <li>Un <b>borrado</b> dentro de una transacción se aplaza hasta después del commit. Fuera de una transacción se
 *       hace en el acto y sus errores se propagan, como antes.</li>
 *   <li>Una <b>subida</b> dentro de una transacción registra una compensación: si la transacción se revierte, el
 *       objeto se borra.</li>
 *   <li>Lo que corre después de terminar la transacción <b>nunca lanza</b>: la transacción ya terminó, y una excepción
 *       ahí no deshace nada, solo ensucia la respuesta. Un fallo deja un huérfano (costo, no pérdida de datos), queda
 *       en el log y suma a {@value #CLEANUP_FAILURES}.</li>
 *   <li>Con estado {@code STATUS_UNKNOWN} (fallo heurístico) no se toca nada: si la fila llegó a la base, borrar su
 *       archivo la dejaría rota; quedarse con un huérfano es el error barato.</li>
 * </ul>
 *
 * <p>Es estático, y no un bean, a propósito: los drivers se construyen a mano en los tests, y esto no tiene estado ni
 * configuración. Las métricas van al registro global de Micrometer, al que Spring Boot une el de la aplicación
 * ({@code management.metrics.use-global-registry}, activo por defecto).
 */
public final class StorageTransactions {

    /** Archivos que no se pudieron limpiar después de terminar la transacción, por operación. */
    public static final String CLEANUP_FAILURES = "uvostore.storage.cleanup.failures";

    private static final Logger log = LoggerFactory.getLogger(StorageTransactions.class);

    private StorageTransactions() {
    }

    /**
     * Después de escribir un objeto: si la transacción en curso se revierte, lo borra. Sin transacción no hace nada,
     * porque no hay nada que pueda deshacer la escritura de la fila.
     */
    public static void discardOnRollback(String key, Consumer<String> remover) {
        if (key == null || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    removeQuietly(key, remover, "rollback");
                }
            }
        });
    }

    /**
     * Borra un objeto cuando ya nada lo referencia: después del commit si hay transacción, en el acto si no la hay.
     * Solo el borrado inmediato propaga sus errores.
     */
    public static void deleteAfterCommit(String key, Consumer<String> remover) {
        if (key == null || key.isBlank()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            remover.accept(key);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                removeQuietly(key, remover, "delete");
            }
        });
    }

    private static void removeQuietly(String key, Consumer<String> remover, String operation) {
        try {
            remover.accept(key);
        } catch (RuntimeException e) {
            // Solo el mensaje: el de S3 trae el código y el request id, que es lo que sirve para buscarlo en AWS.
            log.warn("No se pudo borrar el archivo {} después de la transacción ({}): queda huérfano. {}",
                    key, operation, e.toString());
            Metrics.counter(CLEANUP_FAILURES, "operation", operation).increment();
        }
    }
}
