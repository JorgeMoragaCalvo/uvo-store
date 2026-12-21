import type { BillingState, StoreBilling } from '@/admin/types/admin'

// F3. Textos y fechas de la suscripción de la tienda, compartidos por la franja del layout y la pantalla.

const DATE = new Intl.DateTimeFormat('es-CL', { dateStyle: 'long', timeZone: 'America/Santiago' })
const DATE_TIME = new Intl.DateTimeFormat('es-CL', { dateStyle: 'long', timeStyle: 'short', timeZone: 'America/Santiago' })

/** Un instante ISO, en fecha chilena. */
export function billingDate(value: string | null): string | null {
  return value ? DATE.format(new Date(value)) : null
}

export function billingDateTime(value: string | null): string | null {
  return value ? DATE_TIME.format(new Date(value)) : null
}

/** Una fecha sin hora (AAAA-MM-DD), sin pasar por la zona del navegador. */
export function billingLocalDate(value: string | null): string | null {
  if (!value) return null
  const [y, m, d] = value.split('-').map(Number)
  return new Intl.DateTimeFormat('es-CL', { dateStyle: 'long', timeZone: 'UTC' }).format(new Date(Date.UTC(y, m - 1, d)))
}

export const BILLING_LABELS: Record<BillingState, string> = {
  ACTIVA: 'Al día',
  AVISO: 'Pago vencido',
  RESTRINGIDA: 'Restringida',
  SUSPENDIDA: 'Suspendida',
  BAJA: 'Dada de baja',
}

/** Qué significa el estado para la tienda, en una o dos frases. */
export function billingSummary(b: StoreBilling): string {
  if (b.stale) {
    return 'No hemos podido confirmar la suscripción con UvoPOS en más de tres días. Mientras tanto el panel queda en '
      + 'solo lectura; la tienda sigue vendiendo y los pedidos se siguen atendiendo.'
  }
  const restrict = billingDate(b.restrictAt)
  const suspend = billingDate(b.suspendAt)
  switch (b.state) {
    case 'AVISO':
      return `La suscripción tiene un pago vencido.${restrict ? ` Desde el ${restrict} el panel quedará en solo lectura` : ''}`
        + `${suspend ? ` y desde el ${suspend} la tienda dejará de estar en línea` : ''}. Regulariza el pago en UvoPOS.`
    case 'RESTRINGIDA':
      return 'El panel está en solo lectura por un pago vencido. La tienda sigue vendiendo y los pedidos se siguen '
        + `atendiendo.${suspend ? ` Desde el ${suspend} la tienda dejará de estar en línea.` : ''} Regulariza el pago en UvoPOS.`
    case 'SUSPENDIDA':
      return 'La tienda está suspendida por la suscripción: no está en línea y el panel solo deja revisar pedidos y '
        + 'reembolsar. Se reactiva sola al regularizar el pago en UvoPOS.'
    case 'BAJA':
      return `La suscripción fue cancelada. Los datos se conservan${b.retentionUntil ? ` hasta el ${billingDate(b.retentionUntil)}` : ''}; `
        + 'después pueden eliminarse. Para volver, reactiva la suscripción en UvoPOS.'
    default:
      return 'La suscripción está al día.'
  }
}
