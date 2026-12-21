package org.uvo.uvostore.entity.tenant.enums;

/**
 * F3, contrato v2 §11: el derecho de uso de la tienda según la suscripción de la empresa en AlfozAPI, de menos a más
 * restrictivo (el orden de declaración es el orden de severidad; {@link #atLeast} depende de él).
 *
 * <ul>
 *   <li>{@code ACTIVA}: normal.</li>
 *   <li>{@code AVISO}: normal, con una franja en el panel («tu pago venció»).</li>
 *   <li>{@code RESTRINGIDA}: la tienda sigue vendiendo; el panel queda en lectura salvo la pantalla de suscripción.</li>
 *   <li>{@code SUSPENDIDA}: la vitrina sale de línea (503); el panel solo muestra la suscripción.</li>
 *   <li>{@code BAJA}: como suspendida, con los datos retenidos hasta {@code retention_until}.</li>
 * </ul>
 */
public enum BillingState {
    ACTIVA, AVISO, RESTRINGIDA, SUSPENDIDA, BAJA;

    /** El más restrictivo de los dos. */
    public BillingState atLeast(BillingState other) {
        return other != null && other.ordinal() > ordinal() ? other : this;
    }

    /** La vitrina está fuera de línea. */
    public boolean storefrontOffline() {
        return this == SUSPENDIDA || this == BAJA;
    }
}
