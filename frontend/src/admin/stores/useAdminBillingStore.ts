import { create } from 'zustand'
import { adminApi } from '@/admin/services/adminApi'
import type { StoreBilling } from '@/admin/types/admin'

/**
 * F3. El estado de la suscripción de la tienda, leído una vez por el layout y refrescado cuando una petición choca con
 * un bloqueo (`BILLING_BLOCKED_EVENT`) o el administrador vuelve a la pestaña. Si la lectura falla se conserva lo que
 * había: un error de red no debe esconder la franja ni levantar un bloqueo.
 */
interface BillingState {
  billing: StoreBilling | null
  refresh: () => Promise<void>
  reset: () => void
}

/** Lo emite `handleAdminApiError` ante un 403 `BILLING_*`; un evento y no un import, para no cerrar un ciclo. */
export const BILLING_BLOCKED_EVENT = 'uvostore:billing-blocked'

let inFlight: Promise<void> | null = null

export const useAdminBillingStore = create<BillingState>((set) => ({
  billing: null,
  refresh() {
    if (!inFlight) {
      inFlight = Promise.resolve()
        .then(() => adminApi.billing.get())
        .then((billing) => set({ billing: billing ?? null }))
        .catch(() => undefined)
        .finally(() => {
          inFlight = null
        })
    }
    return inFlight
  },
  reset: () => set({ billing: null }),
}))

/** SUSPENDIDA y BAJA: el panel solo deja ver pedidos y la suscripción. */
export function isPanelSuspended(billing: StoreBilling | null): boolean {
  return billing?.state === 'SUSPENDIDA' || billing?.state === 'BAJA'
}
