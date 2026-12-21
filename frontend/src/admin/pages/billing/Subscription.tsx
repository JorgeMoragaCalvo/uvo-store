import { useEffect } from 'react'
import { Badge } from '@/components/ui/badge'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { useAdminBillingStore } from '@/admin/stores/useAdminBillingStore'
import { BILLING_LABELS, billingDate, billingDateTime, billingLocalDate, billingSummary } from '@/admin/lib/billing'

/**
 * F3. La suscripción de la tienda: en qué estado está, desde cuándo y qué viene. Se paga en UvoPOS, no aquí. Cualquier
 * administrador la ve, en cualquier estado (el backend deja pasar `/api/admin/billing` siempre).
 */
export default function Subscription() {
  const billing = useAdminBillingStore((s) => s.billing)
  const refresh = useAdminBillingStore((s) => s.refresh)

  useEffect(() => {
    void refresh()
  }, [refresh])

  if (!billing) {
    return <p className="text-sm text-muted-foreground">Cargando la suscripción…</p>
  }

  if (!billing.managed) {
    return (
      <Card className="max-w-2xl">
        <CardHeader>
          <CardTitle>Suscripción</CardTitle>
          <CardDescription>Esta tienda no está vinculada a una suscripción de UvoPOS.</CardDescription>
        </CardHeader>
      </Card>
    )
  }

  const rows: [string, string | null][] = [
    ['En este estado desde', billingDate(billing.since)],
    ['Prórroga de pago hasta', billingLocalDate(billing.graceUntil)],
    ['Panel en solo lectura desde', billing.state === 'AVISO' ? billingDate(billing.restrictAt) : null],
    ['Tienda fuera de línea desde', billing.state === 'AVISO' || billing.state === 'RESTRINGIDA' ? billingDate(billing.suspendAt) : null],
    ['Datos conservados hasta', billing.state === 'BAJA' ? billingDate(billing.retentionUntil) : null],
    ['Última confirmación con UvoPOS', billingDateTime(billing.checkedAt)],
  ]

  return (
    <div className="max-w-2xl space-y-4">
      <h1 className="text-2xl font-semibold">Suscripción</h1>
      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2">
            Estado
            <Badge variant={billing.state === 'ACTIVA' ? 'secondary' : 'destructive'}>{BILLING_LABELS[billing.state]}</Badge>
          </CardTitle>
          <CardDescription>{billingSummary(billing)}</CardDescription>
        </CardHeader>
        <CardContent>
          <dl className="grid gap-2 text-sm sm:grid-cols-[auto_1fr] sm:gap-x-6">
            {rows
              .filter(([, value]) => value)
              .map(([label, value]) => (
                <div key={label} className="contents">
                  <dt className="text-muted-foreground">{label}</dt>
                  <dd>{value}</dd>
                </div>
              ))}
          </dl>
          <p className="mt-4 text-sm text-muted-foreground">
            La suscripción se paga y se gestiona en UvoPOS. Al regularizar, este panel se actualiza solo en unos minutos.
          </p>
        </CardContent>
      </Card>
    </div>
  )
}
