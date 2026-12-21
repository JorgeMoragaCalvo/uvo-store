import { Link } from 'react-router-dom'
import { AlertTriangle } from 'lucide-react'
import { cn } from '@/lib/utils'
import { billingSummary } from '@/admin/lib/billing'
import type { StoreBilling } from '@/admin/types/admin'

/**
 * F3. La franja sobre el contenido del panel cuando la suscripción no está al día (o no se pudo confirmar). En
 * SUSPENDIDA y BAJA el layout además reemplaza las secciones bloqueadas por la pantalla de suscripción.
 */
export default function BillingNotice({ billing }: { billing: StoreBilling | null }) {
  if (!billing || (billing.state === 'ACTIVA' && !billing.stale)) return null
  const severe = billing.state !== 'AVISO'
  return (
    <div
      role="status"
      className={cn(
        'flex flex-wrap items-start gap-3 border-b px-4 py-3 text-sm md:px-6',
        severe ? 'border-red-200 bg-red-50 text-red-900' : 'border-amber-200 bg-amber-50 text-amber-900',
      )}
    >
      <AlertTriangle aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
      <p className="min-w-0 flex-1">{billingSummary(billing)}</p>
      <Link to="/admin/suscripcion" className="font-medium underline underline-offset-2">
        Ver suscripción
      </Link>
    </div>
  )
}
