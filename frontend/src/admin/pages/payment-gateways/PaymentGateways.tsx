import { useEffect, useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import LoadFailed from '@/admin/components/LoadFailed'
import { useAdminPaymentGatewaysStore } from '@/admin/stores/useAdminPaymentGatewaysStore'
import type { PaymentGateway, PaymentGatewayAvailability, PaymentGatewayConfigDto } from '@/admin/types/admin'
import BankTransferCard from './BankTransferCard'

interface CredentialField {
  key: string
  label: string
  type?: string
}

interface GatewayDefinition {
  gateway: PaymentGateway
  title: string
  description: string
  fields: CredentialField[]
}

const GATEWAYS: GatewayDefinition[] = [
  {
    gateway: 'WEBPAY',
    title: 'Webpay Plus (Transbank)',
    description:
      'El código de comercio hijo que Transbank te asignó al afiliar tu negocio bajo el Mall de la plataforma.',
    fields: [{ key: 'childCommerceCode', label: 'Código de comercio (childCommerceCode)' }],
  },
  {
    gateway: 'MERCADOPAGO',
    title: 'MercadoPago',
    description: 'Credenciales de tu propia cuenta de MercadoPago (Checkout Pro).',
    fields: [
      { key: 'accessToken', label: 'Access Token', type: 'password' },
      { key: 'publicKey', label: 'Public Key' },
      // M3: required to verify the webhook signature. The backend refuses to enable MercadoPago
      // without it — see AdminPaymentGatewayServiceImpl.
      { key: 'webhookSecret', label: 'Secreto de webhook', type: 'password' },
    ],
  },
]

function GatewayCard({
  definition,
  config,
  availability,
}: {
  definition: GatewayDefinition
  config: PaymentGatewayConfigDto | undefined
  availability: PaymentGatewayAvailability | undefined
}) {
  const update = useAdminPaymentGatewaysStore((state) => state.update)
  const [enabled, setEnabled] = useState(config?.enabled ?? false)
  // IMP-02 / IMP-07. La plataforma no deja activarla: el interruptor solo sirve para apagar una que quedó activada de
  // antes.
  const unavailable = availability?.available === false
  const [values, setValues] = useState<Record<string, string>>({})
  const [saving, setSaving] = useState(false)

  async function handleSave() {
    setSaving(true)
    try {
      const credentials = Object.fromEntries(Object.entries(values).filter(([, v]) => v.trim() !== ''))
      await update(definition.gateway, enabled, credentials)
      setValues({})
      toast.success(`${definition.title} actualizado`)
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo guardar la configuración')
    } finally {
      setSaving(false)
    }
  }

  return (
    <Card>
      <CardHeader>
        <div className="flex items-center justify-between">
          <div>
            <CardTitle>{definition.title}</CardTitle>
            <CardDescription>{definition.description}</CardDescription>
          </div>
          <div className="flex items-center gap-2">
            <Label htmlFor={`${definition.gateway}-enabled`} className="text-sm text-muted-foreground">
              Habilitado
            </Label>
            <Switch
              id={`${definition.gateway}-enabled`}
              checked={enabled}
              onCheckedChange={setEnabled}
              disabled={unavailable && !enabled}
            />
          </div>
        </div>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {unavailable && (
          <p role="note" className="rounded-md border border-border bg-muted p-3 text-sm text-muted-foreground">
            {availability?.reason}
            {config?.enabled && ' Aunque figure como habilitado, no se ofrece en el checkout.'}
          </p>
        )}
        {definition.fields.map((field) => {
          const isSet = config?.credentialsSet?.[field.key]
          return (
            <div key={field.key} className="flex flex-col gap-2">
              <Label htmlFor={`${definition.gateway}-${field.key}`}>
                {field.label} {isSet && <span className="text-xs text-muted-foreground">(configurado)</span>}
              </Label>
              <Input
                id={`${definition.gateway}-${field.key}`}
                type={field.type ?? 'text'}
                placeholder={isSet ? '•••••••• (dejar en blanco para no cambiar)' : ''}
                value={values[field.key] ?? ''}
                onChange={(event) => setValues({ ...values, [field.key]: event.target.value })}
              />
            </div>
          )
        })}
        <div className="flex justify-end">
          <Button onClick={handleSave} disabled={saving}>
            {saving ? 'Guardando…' : 'Guardar'}
          </Button>
        </div>
      </CardContent>
    </Card>
  )
}

export default function PaymentGateways() {
  const configs = useAdminPaymentGatewaysStore((state) => state.configs)
  const availability = useAdminPaymentGatewaysStore((state) => state.availability)
  const loading = useAdminPaymentGatewaysStore((state) => state.loading)
  const failed = useAdminPaymentGatewaysStore((state) => state.failed)
  const fetch = useAdminPaymentGatewaysStore((state) => state.fetch)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    fetch().catch(() => toast.error('No se pudieron cargar las pasarelas de pago'))
  }, [fetch, attempt])

  return (
    <div className="flex flex-col gap-4">
      <div>
        <h1 className="text-2xl font-semibold">Pasarelas de pago</h1>
        <p className="text-sm text-muted-foreground">
          Stripe se configura en Configuración general, pestaña Stripe.
        </p>
      </div>

      {loading ? (
        <p className="text-muted-foreground">Cargando…</p>
      ) : (
        <>
          {/* Sin tarjetas: aparecerían apagadas, y «Guardar» apagaría la que está cobrando. */}
          {failed && (
            <LoadFailed message="No se pudieron cargar las pasarelas de pago." onRetry={() => setAttempt((count) => count + 1)} />
          )}
          <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            {!failed && GATEWAYS.map((definition) => (
              <GatewayCard
                key={definition.gateway}
                definition={definition}
                config={configs.find((c) => c.gateway === definition.gateway)}
                availability={availability.find((a) => a.gateway === definition.gateway)}
              />
            ))}
            <BankTransferCard />
          </div>
        </>
      )}
    </div>
  )
}
