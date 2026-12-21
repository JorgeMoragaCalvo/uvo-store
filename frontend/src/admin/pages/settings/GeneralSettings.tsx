import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { Card, CardContent } from '@/components/ui/card'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import LoadFailed from '@/admin/components/LoadFailed'
import adminApi from '@/admin/services/adminApi'
import { useAdminGeneralSettingsStore } from '@/admin/stores/useAdminGeneralSettingsStore'
import type {
  GeneralSettingsDto,
  GeneralSettingsUpdateRequest,
  PosConnectionKeyView,
  PosResyncSummary,
} from '@/admin/types/admin'

function Field({
  id,
  label,
  value,
  onChange,
  type = 'text',
  disabled,
}: {
  id: string
  label: string
  value: string
  onChange: (value: string) => void
  type?: string
  disabled?: boolean
}) {
  return (
    <div className="flex flex-col gap-2">
      <Label htmlFor={id}>{label}</Label>
      <Input id={id} type={type} value={value} onChange={(e) => onChange(e.target.value)} disabled={disabled} />
    </div>
  )
}

function Toggle({ id, label, checked, onChange, disabled }: { id: string; label: string; checked: boolean; onChange: (v: boolean) => void; disabled?: boolean }) {
  return (
    <div className="flex items-center justify-between rounded-md border px-3 py-2">
      <Label htmlFor={id}>{label}</Label>
      <Switch id={id} checked={checked} onCheckedChange={onChange} disabled={disabled} />
    </div>
  )
}

// For secrets: never pre-filled with the real value (the GET response only carries a "configured"
// flag). Left blank on submit means "no cambiar" — see SettingsServiceImpl.setSecret.
function SecretField({
  id,
  label,
  value,
  configured,
  onChange,
  disabled,
}: {
  id: string
  label: string
  value: string
  configured: boolean
  onChange: (value: string) => void
  disabled?: boolean
}) {
  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-center justify-between">
        <Label htmlFor={id}>{label}</Label>
        <span className={`text-xs ${configured ? 'text-green-600' : 'text-muted-foreground'}`}>
          {configured ? 'Configurado' : 'No configurado'}
        </span>
      </div>
      <Input
        id={id}
        type="password"
        value={value}
        placeholder="Dejar en blanco para no cambiar"
        onChange={(e) => onChange(e.target.value)}
        disabled={disabled}
      />
    </div>
  )
}

function resyncMessage(summary: PosResyncSummary): string {
  const parts = [
    `${summary.checked} productos revisados`,
    `${summary.stockCorrected} con stock corregido`,
    `${summary.catalogCorrected} con precio o datos corregidos`,
  ]
  const pending = summary.pendingInFlight + summary.changedMeanwhile
  if (pending > 0) parts.push(`${pending} pendientes por ventas web en curso`)
  if (summary.missingInPos > 0) parts.push(`${summary.missingInPos} que el POS no devolvió`)
  if (summary.changesApplied) parts.push(`${summary.changesApplied} cambios del POS que no habían llegado`)
  if (summary.commandsResolved) parts.push(`${summary.commandsResolved} cambios de la tienda confirmados con el POS`)
  if (summary.errors.length > 0) parts.push(`${summary.errors.length} con error`)
  return `Resincronización terminada: ${parts.join(', ')}.`
}

// POS-4. Concilia ahora los productos sincronizados, con las mismas reglas que la pasada automática del
// backend (PosReconciliationService). Usa el estado GUARDADO de la integración, no lo que esté sin guardar
// en el formulario: el backend decide con lo guardado.
function PosResync({ disabledReason }: { disabledReason: string | null }) {
  const [running, setRunning] = useState(false)

  async function handleResync() {
    setRunning(true)
    try {
      const summary = await adminApi.pos.resync()
      if (summary.failedConnections > 0) {
        toast.error(`No se pudo leer el catálogo de UvoPOS: ${summary.errors[0] ?? 'motivo desconocido'}`)
      } else {
        toast.success(resyncMessage(summary))
      }
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo resincronizar con UvoPOS')
    } finally {
      setRunning(false)
    }
  }

  return (
    <div className="flex flex-col gap-2 border-t pt-4">
      <p className="text-sm font-medium">Resincronizar con UvoPOS</p>
      <p className="text-sm text-muted-foreground">
        Compara el stock y el precio de los productos sincronizados con lo que tiene el POS y corrige los que
        difieran. Los productos con ventas web que el POS todavía no registró quedan para la próxima pasada
        automática.
      </p>
      {disabledReason && (
        <p id="pos-resync-hint" className="text-xs text-muted-foreground">
          {disabledReason}
        </p>
      )}
      <div>
        <Button
          type="button"
          variant="outline"
          onClick={handleResync}
          disabled={disabledReason !== null || running}
          aria-describedby={disabledReason ? 'pos-resync-hint' : undefined}
        >
          {running ? 'Resincronizando…' : 'Resincronizar ahora'}
        </Button>
      </div>
    </div>
  )
}

// IMP-08. Las llaves de la conexión con UvoPOS (contrato §2), sin secretos, y la revocación inmediata de una. La alta
// y la rotación van por el formulario: un key_id nuevo con su secreto es una rotación y la anterior vive 7 días.
function PosKeys({ refreshKey, onChanged }: { refreshKey: number; onChanged: () => void }) {
  const [keys, setKeys] = useState<PosConnectionKeyView[]>([])
  const [failed, setFailed] = useState(false)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)
  const [revoking, setRevoking] = useState<string | null>(null)

  useEffect(() => {
    adminApi.pos
      .keys()
      .then((list) => {
        setKeys(list)
        setFailed(false)
      })
      .catch(() => {
        toast.error('No se pudieron cargar las llaves de la conexión')
        setKeys([])
        setFailed(true)
      })
  }, [refreshKey, attempt])

  function retry() {
    setFailed(false)
    setAttempt((count) => count + 1)
  }

  async function revoke(key: PosConnectionKeyView) {
    setRevoking(key.keyId)
    try {
      setKeys(await adminApi.pos.revokeKey(key.direction, key.keyId))
      toast.success(`Llave ${key.keyId} revocada`)
      onChanged()
    } catch (err) {
      toast.error((err as { message?: string })?.message ?? 'No se pudo revocar la llave')
    } finally {
      setRevoking(null)
    }
  }

  if (failed) {
    return (
      <div className="border-t pt-4">
        <p className="text-sm font-medium">Llaves de la conexión</p>
        <LoadFailed message="No se pudieron cargar las llaves de la conexión." onRetry={retry} />
      </div>
    )
  }

  if (keys.length === 0) return null

  return (
    <div className="flex flex-col gap-2 border-t pt-4">
      <p className="text-sm font-medium">Llaves de la conexión</p>
      <ul className="flex flex-col gap-2">
        {keys.map((key) => (
          <li key={`${key.direction}-${key.keyId}`}
            className="flex flex-col gap-2 rounded-md border px-3 py-2 sm:flex-row sm:items-center sm:justify-between">
            <span className="text-sm">
              {key.direction === 'OUTBOUND' ? 'Tienda→POS' : 'POS→tienda'} · <code>{key.keyId}</code>{' '}
              <span className="text-xs text-muted-foreground">
                {key.revokedAt
                  ? 'revocada'
                  : !key.usable
                    ? 'retirada'
                    : key.retiresAt
                      ? `se retira el ${new Date(key.retiresAt).toLocaleDateString('es-CL')}`
                      : 'vigente'}
              </span>
            </span>
            {key.usable && (
              <Button type="button" variant="outline" size="sm" disabled={revoking === key.keyId}
                onClick={() => revoke(key)}>
                Revocar
              </Button>
            )}
          </li>
        ))}
      </ul>
    </div>
  )
}

export default function GeneralSettings() {
  const settings = useAdminGeneralSettingsStore((state) => state.settings)
  const loading = useAdminGeneralSettingsStore((state) => state.loading)
  const failed = useAdminGeneralSettingsStore((state) => state.failed)
  const fetch = useAdminGeneralSettingsStore((state) => state.fetch)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    fetch().catch(() => toast.error('No se pudo cargar la configuración'))
  }, [fetch, attempt])

  if (failed) {
    return (
      <div>
        <h1 className="text-2xl font-semibold">Configuración general</h1>
        <LoadFailed message="No se pudo cargar la configuración." onRetry={() => setAttempt((count) => count + 1)} />
      </div>
    )
  }

  if (loading || !settings) {
    return <p className="text-muted-foreground">Cargando…</p>
  }

  // Keyed by the fact settings just loaded, so local form state initializes fresh instead of
  // needing an effect to resync it whenever the store's `settings` object changes.
  return <GeneralSettingsForm key="loaded" initial={settings} />
}

function toUpdateRequest(dto: GeneralSettingsDto): GeneralSettingsUpdateRequest {
  const {
    stripeSecretKeyConfigured,
    posIntegrationAvailable,
    posConnectionActive,
    posOutboundKeyId,
    posInboundKeyId,
    ...rest
  } = dto
  return {
    ...rest,
    stripeSecretKey: '',
    posOutboundKeyId: posOutboundKeyId ?? '',
    posOutboundSecret: '',
    posInboundKeyId: posInboundKeyId ?? '',
    posInboundSecret: '',
  }
}

function GeneralSettingsForm({ initial }: { initial: GeneralSettingsDto }) {
  const update = useAdminGeneralSettingsStore((state) => state.update)
  // Lo que está guardado en el backend, no lo que se está editando. posSyncEnabled va aquí por la
  // resincronización, que decide con lo guardado.
  const [configured, setConfigured] = useState({
    stripeSecretKey: initial.stripeSecretKeyConfigured,
    posConnectionActive: initial.posConnectionActive,
    posOutboundKeyId: initial.posOutboundKeyId,
    posInboundKeyId: initial.posInboundKeyId,
    posSyncEnabled: initial.posSyncEnabled,
  })
  // Para volver a leer las llaves después de guardar o de revocar una.
  const [keysVersion, setKeysVersion] = useState(0)
  const [form, setForm] = useState<GeneralSettingsUpdateRequest>(toUpdateRequest(initial))
  const [saving, setSaving] = useState(false)
  // IMP-07. Si la plataforma no ofrece Stripe (STRIPE_ENABLED=false), el motivo; null si se puede activar.
  const [stripeUnavailable, setStripeUnavailable] = useState<string | null>(null)

  useEffect(() => {
    adminApi.paymentGateways
      .availability()
      .then((list) => {
        const stripe = list.find((a) => a.gateway === 'STRIPE')
        setStripeUnavailable(stripe && !stripe.available ? stripe.reason : null)
      })
      // Sin la respuesta se deja como estaba: el backend rechaza igual activarlo y lo dice.
      .catch(() => setStripeUnavailable(null))
  }, [])

  function set<K extends keyof GeneralSettingsUpdateRequest>(key: K, value: GeneralSettingsUpdateRequest[K]) {
    setForm((prev) => ({ ...prev, [key]: value }))
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    setSaving(true)
    try {
      // Una tienda que tenía Stripe activado de antes guarda el formulario con Stripe apagado: la plataforma ya no
      // lo ofrece y el backend rechazaría el formulario entero.
      const updated = await update(stripeUnavailable ? { ...form, stripeEnabled: false } : form)
      if (stripeUnavailable) set('stripeEnabled', false)
      toast.success('Configuración guardada')
      setConfigured({
        stripeSecretKey: updated.stripeSecretKeyConfigured,
        posConnectionActive: updated.posConnectionActive,
        posOutboundKeyId: updated.posOutboundKeyId,
        posInboundKeyId: updated.posInboundKeyId,
        posSyncEnabled: updated.posSyncEnabled,
      })
      set('stripeSecretKey', '')
      set('posOutboundSecret', '')
      set('posInboundSecret', '')
      setKeysVersion((version) => version + 1)
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo guardar la configuración')
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <h1 className="text-2xl font-semibold">Configuración general</h1>

      <form className="flex flex-col gap-4" onSubmit={handleSubmit}>
        <Tabs defaultValue="general">
          {/* La base fija h-8 con una variante de grupo: un h-auto suelto no la pisa, y la segunda fila
              de pestañas quedaba fuera de la barra, encima de la tarjeta. */}
          <TabsList className="flex-wrap group-data-horizontal/tabs:h-auto">
            <TabsTrigger value="general">General</TabsTrigger>
            <TabsTrigger value="currency">Moneda</TabsTrigger>
            <TabsTrigger value="shipping">Envío</TabsTrigger>
            <TabsTrigger value="checkout">Checkout</TabsTrigger>
            <TabsTrigger value="stripe">Stripe</TabsTrigger>
            <TabsTrigger value="pos">POS</TabsTrigger>
            <TabsTrigger value="seo">SEO</TabsTrigger>
            <TabsTrigger value="social">Redes</TabsTrigger>
          </TabsList>

          <TabsContent value="general">
            <Card>
              <CardContent className="grid grid-cols-1 gap-4 pt-6 sm:grid-cols-2">
                <Field id="storeName" label="Nombre de la tienda" value={form.storeName} onChange={(v) => set('storeName', v)} />
                <Field id="storeEmail" label="Correo de la tienda" value={form.storeEmail} onChange={(v) => set('storeEmail', v)} />
                <Field id="storePhone" label="Teléfono de la tienda" value={form.storePhone} onChange={(v) => set('storePhone', v)} />
                <Field id="adminEmail" label="Correo de notificaciones" value={form.adminEmail} onChange={(v) => set('adminEmail', v)} />
              </CardContent>
            </Card>
          </TabsContent>

          <TabsContent value="currency">
            <Card>
              <CardContent className="grid grid-cols-1 gap-4 pt-6 sm:grid-cols-2">
                {/* F17: era un campo de texto libre. La divisa sale de un catálogo —hoy solo CLP,
                    porque es la única que el sistema puede cobrar de verdad— y el backend rechaza
                    cualquier otra, así que dejar teclear aquí solo servía para producir un 400. */}
                <div className="flex flex-col gap-2">
                  <Label htmlFor="currency">Moneda</Label>
                  <Select value={form.currency || 'CLP'} onValueChange={(v) => set('currency', v)}>
                    <SelectTrigger id="currency">
                      <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                      <SelectItem value="CLP">CLP — peso chileno</SelectItem>
                    </SelectContent>
                  </Select>
                </div>
                <Field id="currencySymbol" label="Símbolo" value={form.currencySymbol} onChange={(v) => set('currencySymbol', v)} />
                {/* F17: `number` en los tres campos de dinero. No sustituye a la validación del
                    servidor —la API se puede llamar directamente— pero evita el caso que la motivó:
                    teclear letras en la tasa de impuesto y dejar la tienda sin poder vender. */}
                <Field id="taxRate" label="Tasa de impuesto (%)" type="number" value={form.taxRate} onChange={(v) => set('taxRate', v)} />
                <Toggle
                  id="pricesIncludeTax"
                  label="Los precios ya incluyen impuesto"
                  checked={form.pricesIncludeTax}
                  onChange={(v) => set('pricesIncludeTax', v)}
                />
              </CardContent>
            </Card>
          </TabsContent>

          <TabsContent value="shipping">
            <Card>
              <CardContent className="grid grid-cols-1 gap-4 pt-6 sm:grid-cols-2">
                <Toggle id="shippingEnabled" label="Envío habilitado" checked={form.shippingEnabled} onChange={(v) => set('shippingEnabled', v)} />
                <Field
                  id="defaultShippingCost"
                  label="Costo de envío por defecto"
                  type="number"
                  value={form.defaultShippingCost}
                  onChange={(v) => set('defaultShippingCost', v)}
                />
                <Toggle
                  id="freeShippingEnabled"
                  label="Envío gratis habilitado"
                  checked={form.freeShippingEnabled}
                  onChange={(v) => set('freeShippingEnabled', v)}
                />
                <Field
                  id="freeShippingThreshold"
                  label="Monto mínimo para envío gratis"
                  type="number"
                  value={form.freeShippingThreshold}
                  onChange={(v) => set('freeShippingThreshold', v)}
                />
              </CardContent>
            </Card>
          </TabsContent>

          <TabsContent value="checkout">
            <Card>
              <CardContent className="grid grid-cols-1 gap-4 pt-6 sm:grid-cols-2">
                <Toggle
                  id="allowGuestCheckout"
                  label="Permitir compra como invitado"
                  checked={form.allowGuestCheckout}
                  onChange={(v) => set('allowGuestCheckout', v)}
                />
                <Toggle id="requirePhone" label="Teléfono obligatorio" checked={form.requirePhone} onChange={(v) => set('requirePhone', v)} />
                <Toggle
                  id="requireCompany"
                  label="Empresa/razón social obligatoria"
                  checked={form.requireCompany}
                  onChange={(v) => set('requireCompany', v)}
                />
              </CardContent>
            </Card>
          </TabsContent>

          <TabsContent value="stripe">
            <Card>
              <CardContent className="grid grid-cols-1 gap-4 pt-6 sm:grid-cols-2">
                {stripeUnavailable && (
                  <p role="note" className="rounded-md border border-border bg-muted p-3 text-sm text-muted-foreground sm:col-span-2">
                    {stripeUnavailable}
                    {form.stripeEnabled && ' Aunque figure como habilitado, no se ofrece en el checkout y se desactiva al guardar.'}
                  </p>
                )}
                <Toggle
                  id="stripeEnabled"
                  label="Stripe habilitado"
                  checked={form.stripeEnabled}
                  onChange={(v) => set('stripeEnabled', v)}
                  disabled={stripeUnavailable !== null && !form.stripeEnabled}
                />
                <Field id="stripePublicKey" label="Public key" value={form.stripePublicKey} onChange={(v) => set('stripePublicKey', v)} />
                <SecretField
                  id="stripeSecretKey"
                  label="Secret key"
                  value={form.stripeSecretKey}
                  configured={configured.stripeSecretKey}
                  onChange={(v) => set('stripeSecretKey', v)}
                />
              </CardContent>
            </Card>
          </TabsContent>

          <TabsContent value="pos">
            <Card>
              <CardContent className="flex flex-col gap-4 pt-6">
                {/*
                  PROD-12: el interruptor de abajo existía desde siempre y hasta ahora no lo leía nadie,
                  así que apagarlo no apagaba nada. Ya decide de verdad, pero por encima de él hay un
                  interruptor de plataforma: notificar una orden al POS emite un documento tributario y
                  el contrato de idempotencia del receptor no está confirmado. Si está apagado se dice,
                  en vez de dejar un formulario que parece hacer algo.
                */}
                {initial.posIntegrationAvailable ? (
                  <p className="text-sm text-muted-foreground">
                    Opcional — solo necesario si tu tienda sincroniza stock/productos con UvoPOS.
                  </p>
                ) : (
                  <p className="text-sm text-muted-foreground">
                    La integración con UvoPOS está deshabilitada en esta instalación, así que estos datos
                    no tendrían efecto. Se habilita desde la configuración del servidor, una vez validada
                    la emisión de documentos con el POS.
                  </p>
                )}
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                  <Toggle
                    id="posSyncEnabled"
                    label="Sincronización con POS habilitada"
                    checked={form.posSyncEnabled}
                    onChange={(v) => set('posSyncEnabled', v)}
                    disabled={!initial.posIntegrationAvailable}
                  />
                  <Field
                    id="posApiUrl"
                    label="URL de la API del POS"
                    value={form.posApiUrl}
                    onChange={(v) => set('posApiUrl', v)}
                    disabled={!initial.posIntegrationAvailable}
                  />
                  <Field
                    id="posCompanyId"
                    label="Empresa del POS (company_id)"
                    value={form.posCompanyId == null ? '' : String(form.posCompanyId)}
                    onChange={(v) => set('posCompanyId', v.trim() === '' ? null : Number(v))}
                    disabled={!initial.posIntegrationAvailable}
                  />
                  <Field
                    id="posOutboundKeyId"
                    label="key_id de la llave tienda→POS"
                    value={form.posOutboundKeyId}
                    onChange={(v) => set('posOutboundKeyId', v)}
                    disabled={!initial.posIntegrationAvailable}
                  />
                  <SecretField
                    id="posOutboundSecret"
                    label="Secreto de la llave tienda→POS (base64)"
                    value={form.posOutboundSecret}
                    configured={configured.posOutboundKeyId != null}
                    onChange={(v) => set('posOutboundSecret', v)}
                    disabled={!initial.posIntegrationAvailable}
                  />
                  <Field
                    id="posInboundKeyId"
                    label="key_id de la llave POS→tienda"
                    value={form.posInboundKeyId}
                    onChange={(v) => set('posInboundKeyId', v)}
                    disabled={!initial.posIntegrationAvailable}
                  />
                  <SecretField
                    id="posInboundSecret"
                    label="Secreto de la llave POS→tienda (base64)"
                    value={form.posInboundSecret}
                    configured={configured.posInboundKeyId != null}
                    onChange={(v) => set('posInboundSecret', v)}
                    disabled={!initial.posIntegrationAvailable}
                  />
                </div>
                <p className="text-xs text-muted-foreground">
                  Las dos llaves las entrega UvoPOS. Para rotar una, escribe su key_id nuevo con su secreto: la
                  anterior sigue sirviendo 7 días.
                </p>
                <PosKeys refreshKey={keysVersion} onChanged={() => setKeysVersion((version) => version + 1)} />
                <PosResync
                  disabledReason={
                    !initial.posIntegrationAvailable
                      ? 'Se habilita junto con la integración con UvoPOS.'
                      : !configured.posConnectionActive
                        ? 'Configura y guarda las dos llaves de UvoPOS para poder resincronizar.'
                        : !configured.posSyncEnabled
                          ? 'Activa y guarda la sincronización con POS para poder resincronizar.'
                          : null
                  }
                />
              </CardContent>
            </Card>
          </TabsContent>

          <TabsContent value="seo">
            <Card>
              <CardContent className="grid grid-cols-1 gap-4 pt-6">
                <Field id="metaTitle" label="Meta título" value={form.metaTitle} onChange={(v) => set('metaTitle', v)} />
                <Field id="metaDescription" label="Meta descripción" value={form.metaDescription} onChange={(v) => set('metaDescription', v)} />
                <Field id="metaKeywords" label="Meta keywords" value={form.metaKeywords} onChange={(v) => set('metaKeywords', v)} />
              </CardContent>
            </Card>
          </TabsContent>

          <TabsContent value="social">
            <Card>
              <CardContent className="grid grid-cols-1 gap-4 pt-6 sm:grid-cols-2">
                <Field id="facebookUrl" label="Facebook" value={form.facebookUrl} onChange={(v) => set('facebookUrl', v)} />
                <Field id="instagramUrl" label="Instagram" value={form.instagramUrl} onChange={(v) => set('instagramUrl', v)} />
                <Field id="twitterUrl" label="Twitter / X" value={form.twitterUrl} onChange={(v) => set('twitterUrl', v)} />
              </CardContent>
            </Card>
          </TabsContent>
        </Tabs>

        <div className="flex justify-end">
          <Button type="submit" disabled={saving}>
            {saving ? 'Guardando…' : 'Guardar cambios'}
          </Button>
        </div>
      </form>
    </div>
  )
}
