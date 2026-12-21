package org.uvo.uvostore.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.TransactionDefinition;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * El {@link JpaTransactionManager} de siempre, más un punto para correr trabajo en el mismo hilo <b>después de que la
 * transacción devolvió su conexión al pool</b>.
 *
 * <p>Por qué hace falta. Spring configura Hibernate con {@code DELAYED_ACQUISITION_AND_HOLD}
 * ({@code HibernateJpaVendorAdapter}), así que la conexión de una transacción vuelve al pool recién cuando se cierra su
 * {@code EntityManager}, en la limpieza final, y eso ocurre <i>después</i> de los callbacks de {@code AFTER_COMMIT}.
 * Un listener {@code AFTER_COMMIT} que abre una transacción nueva ({@code REQUIRES_NEW}) pide entonces una segunda
 * conexión mientras retiene la primera. Con tantos hilos así como conexiones tiene el pool, todos esperan una segunda
 * que nadie suelta: la prueba de carga de la F6 lo vio con 16 pagos a la vez y un pool de 10 (8 pagos sin descontar
 * stock y una venta al POS en {@code FAILED}). Spring no ofrece un gancho posterior a esa limpieza, por eso este.
 *
 * <p>Cómo. Cuenta las transacciones físicas abiertas en el hilo ({@code doBegin} suma, {@code doCleanupAfterCompletion}
 * resta, y los dos solo corren para una transacción nueva, no para una que se une a otra). Lo encolado con
 * {@link #runAfterConnectionRelease} corre cuando la cuenta vuelve a cero, es decir, cuando el hilo ya no retiene
 * ninguna conexión: tras la transacción más externa, haya terminado en commit o en rollback. Corre en el mismo hilo y
 * antes de volver al llamador, así que quien confirmó un pago sigue viendo el stock ya descontado.
 */
public class ReleasingJpaTransactionManager extends JpaTransactionManager {

    private static final Logger log = LoggerFactory.getLogger(ReleasingJpaTransactionManager.class);

    private static final ThreadLocal<Integer> DEPTH = new ThreadLocal<>();
    private static final ThreadLocal<Deque<Runnable>> PENDING = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> DRAINING = new ThreadLocal<>();

    /**
     * Corre {@code work} cuando el hilo ya no tenga una transacción física abierta. Devuelve {@code false} si no hay
     * ninguna abierta (o este gestor no es el que la abrió): entonces quien llama debe correrlo él mismo, ya.
     */
    public static boolean runAfterConnectionRelease(Runnable work) {
        if (depth() == 0) {
            return false;
        }
        Deque<Runnable> pending = PENDING.get();
        if (pending == null) {
            pending = new ArrayDeque<>();
            PENDING.set(pending);
        }
        pending.add(work);
        return true;
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        super.doBegin(transaction, definition);
        DEPTH.set(depth() + 1);
    }

    @Override
    protected void doCleanupAfterCompletion(Object transaction) {
        int remaining;
        try {
            super.doCleanupAfterCompletion(transaction);
        } finally {
            remaining = Math.max(0, depth() - 1);
            if (remaining == 0) {
                DEPTH.remove();
            } else {
                DEPTH.set(remaining);
            }
        }
        if (remaining == 0) {
            drain();
        }
    }

    private static void drain() {
        if (Boolean.TRUE.equals(DRAINING.get())) {
            // Un trabajo encolado abrió y cerró su propia transacción: el bucle de abajo sigue con el resto.
            return;
        }
        DRAINING.set(Boolean.TRUE);
        try {
            Deque<Runnable> pending = PENDING.get();
            Runnable next;
            while (pending != null && (next = pending.poll()) != null) {
                try {
                    next.run();
                } catch (RuntimeException e) {
                    // Quien encola maneja sus errores; esto solo evita que uno deje sin correr a los demás.
                    log.error("Falló un trabajo posterior a la transacción error={}", e.getMessage(), e);
                }
            }
        } finally {
            PENDING.remove();
            DRAINING.remove();
        }
    }

    private static int depth() {
        Integer depth = DEPTH.get();
        return depth == null ? 0 : depth;
    }
}
