import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'
import { Switch } from '@/components/ui/switch'
import { Badge } from '@/components/ui/badge'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { LoadFailedPage } from '@/admin/components/LoadFailed'
import adminApi from '@/admin/services/adminApi'
import type {
  ShippingCarrier,
  ShippingMethodDto,
  ShippingMethodKind,
  ShippingMethodRequest,
  Weekday,
} from '@/admin/types/admin'

interface FormState {
  name: string
  code: string
  description: string
  type: ShippingMethodKind
  hasApiIntegration: boolean
  carrier: ShippingCarrier | ''
  minDeliveryDays: string
  maxDeliveryDays: string
  active: boolean
  sortOrder: string
  // V47.
  deliveryDateEnabled: boolean
  deliveryWeekdays: Weekday[]
  deliveryLeadDays: string
  deliveryCutoffTime: string
  deliveryWindowDays: string
}

// V47. De lunes a domingo, en el orden en que se muestran y se mandan.
const WEEKDAYS: { value: Weekday; label: string }[] = [
  { value: 'MONDAY', label: 'Lunes' },
  { value: 'TUESDAY', label: 'Martes' },
  { value: 'WEDNESDAY', label: 'Miércoles' },
  { value: 'THURSDAY', label: 'Jueves' },
  { value: 'FRIDAY', label: 'Viernes' },
  { value: 'SATURDAY', label: 'Sábado' },
  { value: 'SUNDAY', label: 'Domingo' },
]

const EMPTY_FORM: FormState = {
  name: '',
  code: '',
  description: '',
  type: 'courier',
  hasApiIntegration: false,
  carrier: '',
  minDeliveryDays: '',
  maxDeliveryDays: '',
  active: true,
  sortOrder: '0',
  // Lo mismo que un método nuevo en el servidor: de lunes a sábado, desde mañana y hasta 30 días adelante.
  deliveryDateEnabled: false,
  deliveryWeekdays: ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY'],
  deliveryLeadDays: '1',
  deliveryCutoffTime: '',
  deliveryWindowDays: '30',
}

const CREDENTIAL_FIELDS: Record<string, { key: string; label: string }[]> = {
  CHILEXPRESS: [
    { key: 'subscriptionKey', label: 'Subscription Key' },
    { key: 'originCountyCode', label: 'Código de comuna de origen' },
  ],
  CORREOS_CHILE: [],
}

// Solo para la etiqueta. Qué transportistas se pueden elegir lo decide el backend (PROD-12): antes esto
// eran dos <SelectItem> escritos a mano, y uno de los dos —Correos de Chile— es un placeholder que nunca
// cotiza, así que se podía configurar y activar un despacho que el checkout no mostraba jamás.
const CARRIER_LABELS: Record<string, string> = {
  CHILEXPRESS: 'Chilexpress',
  CORREOS_CHILE: 'Correos de Chile',
}

function toNumberOrNull(value: string): number | null {
  return value.trim() === '' ? null : Number(value)
}

export default function MethodForm() {
  const { id } = useParams()
  const isEdit = Boolean(id)
  const navigate = useNavigate()

  const [form, setForm] = useState<FormState>(EMPTY_FORM)
  const [credentialsSet, setCredentialsSet] = useState<Record<string, boolean>>({})
  const [credentialInputs, setCredentialInputs] = useState<Record<string, string>>({})
  const [availableCarriers, setAvailableCarriers] = useState<string[]>([])
  const [loading, setLoading] = useState(isEdit)
  const [loadFailed, setLoadFailed] = useState(false)
  // Sube con «Reintentar»: vuelve a pedir lo que no cargó.
  const [attempt, setAttempt] = useState(0)
  const [saving, setSaving] = useState(false)
  const [savingCredentials, setSavingCredentials] = useState(false)

  // PROD-12: un fallo aquí deja la lista vacía, que es el lado seguro — no se ofrece un transportista
  // que no se pudo confirmar.
  useEffect(() => {
    adminApi.shippingCarriers
      .available()
      .then(setAvailableCarriers)
      .catch(() => setAvailableCarriers([]))
  }, [])

  useEffect(() => {
    if (!id) return
    adminApi.shippingMethods
      .getById(Number(id))
      .then((method: ShippingMethodDto) => {
        setForm({
          name: method.name,
          code: method.code,
          description: method.description ?? '',
          type: method.type,
          hasApiIntegration: method.hasApiIntegration,
          carrier: method.carrier ?? '',
          minDeliveryDays: method.minDeliveryDays != null ? String(method.minDeliveryDays) : '',
          maxDeliveryDays: method.maxDeliveryDays != null ? String(method.maxDeliveryDays) : '',
          active: method.active,
          sortOrder: String(method.sortOrder),
          deliveryDateEnabled: method.deliveryDateEnabled,
          deliveryWeekdays: method.deliveryWeekdays,
          deliveryLeadDays: String(method.deliveryLeadDays),
          deliveryCutoffTime: method.deliveryCutoffTime ?? '',
          deliveryWindowDays: String(method.deliveryWindowDays),
        })
        setCredentialsSet(method.credentialsSet)
      })
      .catch(() => {
        setLoadFailed(true)
        toast.error('No se pudo cargar el método')
      })
      .finally(() => setLoading(false))
  }, [id, attempt])

  function retryLoad() {
    setLoadFailed(false)
    setLoading(true)
    setAttempt((count) => count + 1)
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    setSaving(true)
    try {
      const request: ShippingMethodRequest = {
        name: form.name,
        code: form.code,
        description: form.description || null,
        type: form.type,
        hasApiIntegration: form.hasApiIntegration,
        carrier: form.hasApiIntegration && form.carrier ? form.carrier : null,
        minDeliveryDays: toNumberOrNull(form.minDeliveryDays),
        maxDeliveryDays: toNumberOrNull(form.maxDeliveryDays),
        active: form.active,
        sortOrder: Number(form.sortOrder) || 0,
        // V47. Un número vacío no se manda (queda el que había); la hora vacía quita la hora de corte.
        deliveryDateEnabled: form.deliveryDateEnabled,
        deliveryWeekdays: WEEKDAYS.map((day) => day.value).filter((day) => form.deliveryWeekdays.includes(day)),
        deliveryLeadDays: toNumberOrNull(form.deliveryLeadDays) ?? undefined,
        deliveryCutoffTime: form.deliveryCutoffTime,
        deliveryWindowDays: toNumberOrNull(form.deliveryWindowDays) ?? undefined,
      }

      if (isEdit) {
        await adminApi.shippingMethods.update(Number(id), request)
        toast.success('Método actualizado')
      } else {
        await adminApi.shippingMethods.create(request)
        toast.success('Método creado')
      }
      navigate('/admin/shipping/methods')
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo guardar el método')
    } finally {
      setSaving(false)
    }
  }

  async function handleSaveCredentials() {
    if (!id) return
    setSavingCredentials(true)
    try {
      const updated = await adminApi.shippingMethods.updateCredentials(Number(id), credentialInputs)
      setCredentialsSet(updated.credentialsSet)
      setCredentialInputs({})
      toast.success('Credenciales guardadas')
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudieron guardar las credenciales')
    } finally {
      setSavingCredentials(false)
    }
  }

  if (loading) {
    return <p className="text-muted-foreground">Cargando…</p>
  }

  if (loadFailed) {
    return (
      <LoadFailedPage
        title="Editar método"
        message="No se pudo cargar el método."
        backLabel="Volver a los métodos de envío"
        onBack={() => navigate('/admin/shipping/methods')}
        onRetry={retryLoad}
      />
    )
  }

  const credentialFields = form.carrier ? (CREDENTIAL_FIELDS[form.carrier] ?? []) : []

  return (
    <div className="flex flex-col gap-4">
      <h1 className="text-2xl font-semibold">{isEdit ? 'Editar método' : 'Nuevo método'}</h1>

      <form className="flex flex-col gap-4" onSubmit={handleSubmit}>
        <Card>
          <CardHeader>
            <CardTitle>Información general</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            <div className="grid gap-4 sm:grid-cols-2">
              <div className="flex flex-col gap-2">
                <Label htmlFor="name">Nombre</Label>
                <Input id="name" required value={form.name} onChange={(event) => setForm({ ...form, name: event.target.value })} />
              </div>
              <div className="flex flex-col gap-2">
                <Label htmlFor="code">Código</Label>
                <Input id="code" required value={form.code} onChange={(event) => setForm({ ...form, code: event.target.value })} />
              </div>
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="description">Descripción</Label>
              <Textarea
                id="description"
                rows={2}
                value={form.description}
                placeholder={
                  form.type === 'pickup' ? 'Ej.: Av. Matta 1234, Santiago. Lunes a viernes de 10:00 a 18:00.' : undefined
                }
                aria-describedby="description-hint"
                onChange={(event) => setForm({ ...form, description: event.target.value })}
              />
              <p id="description-hint" className="text-xs text-muted-foreground">
                {form.type === 'pickup'
                  ? 'Escribe la dirección y el horario de retiro: es lo que leerá el comprador en el checkout y en su correo.'
                  : 'La ve el comprador en el checkout, debajo del nombre y el plazo.'}
              </p>
            </div>
            <div className="grid gap-4 sm:grid-cols-3">
              <div className="flex flex-col gap-2">
                <Label htmlFor="method-type">Tipo</Label>
                <Select value={form.type} onValueChange={(value) => setForm({ ...form, type: value as ShippingMethodKind })}>
                  <SelectTrigger id="method-type">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="courier">Courier</SelectItem>
                    <SelectItem value="pickup">Retiro en tienda</SelectItem>
                    <SelectItem value="custom">Personalizado</SelectItem>
                  </SelectContent>
                </Select>
              </div>
              <div className="flex flex-col gap-2">
                <Label htmlFor="minDeliveryDays">Días mín. de entrega</Label>
                <Input
                  id="minDeliveryDays"
                  type="number"
                  min={0}
                  value={form.minDeliveryDays}
                  onChange={(event) => setForm({ ...form, minDeliveryDays: event.target.value })}
                />
              </div>
              <div className="flex flex-col gap-2">
                <Label htmlFor="maxDeliveryDays">Días máx. de entrega</Label>
                <Input
                  id="maxDeliveryDays"
                  type="number"
                  min={0}
                  value={form.maxDeliveryDays}
                  onChange={(event) => setForm({ ...form, maxDeliveryDays: event.target.value })}
                />
              </div>
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="sortOrder">Orden</Label>
              <Input
                id="sortOrder"
                type="number"
                value={form.sortOrder}
                onChange={(event) => setForm({ ...form, sortOrder: event.target.value })}
              />
            </div>
            <div className="flex items-center justify-between rounded-md border px-3 py-2">
              <Label htmlFor="active">Activo</Label>
              <Switch id="active" checked={form.active} onCheckedChange={(checked) => setForm({ ...form, active: checked })} />
            </div>
          </CardContent>
        </Card>

        <DeliveryDateCard form={form} setForm={setForm} />

        <Card>
          <CardHeader>
            <CardTitle>Integración con transportista</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            <div className="flex items-center justify-between rounded-md border px-3 py-2">
              <Label htmlFor="hasApiIntegration">Cotizar automáticamente con un transportista</Label>
              <Switch
                id="hasApiIntegration"
                checked={form.hasApiIntegration}
                onCheckedChange={(checked) => setForm({ ...form, hasApiIntegration: checked })}
                disabled={availableCarriers.length === 0}
              />
            </div>
            {availableCarriers.length === 0 ? (
              <p className="text-sm text-muted-foreground">
                No hay transportistas habilitados en esta instalación. Usa tarifas propias por zona: una
                cotización automática requiere homologar antes el contrato del transportista y el mapeo de
                comunas.
              </p>
            ) : (
              form.hasApiIntegration && (
                <div className="flex flex-col gap-2">
                  <Label htmlFor="carrier">Transportista</Label>
                  <Select
                    value={form.carrier || undefined}
                    onValueChange={(value) => setForm({ ...form, carrier: value as ShippingCarrier })}
                  >
                    <SelectTrigger id="carrier">
                      <SelectValue placeholder="Selecciona un transportista" />
                    </SelectTrigger>
                    <SelectContent>
                      {availableCarriers.map((carrier) => (
                        <SelectItem key={carrier} value={carrier}>
                          {CARRIER_LABELS[carrier] ?? carrier}
                        </SelectItem>
                      ))}
                    </SelectContent>
                  </Select>
                </div>
              )
            )}
          </CardContent>
        </Card>

        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => navigate('/admin/shipping/methods')}>
            Cancelar
          </Button>
          <Button type="submit" disabled={saving}>
            {saving ? 'Guardando…' : 'Guardar'}
          </Button>
        </div>
      </form>

      {isEdit && form.hasApiIntegration && form.carrier && credentialFields.length > 0 && (
        <Card>
          <CardHeader>
            <CardTitle>Credenciales de {form.carrier}</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            {credentialFields.map((field) => (
              <div key={field.key} className="flex flex-col gap-2">
                <Label htmlFor={`cred-${field.key}`}>
                  {field.label}{' '}
                  {credentialsSet[field.key] && (
                    <Badge variant="outline" className="ml-2">
                      Configurada
                    </Badge>
                  )}
                </Label>
                <Input
                  id={`cred-${field.key}`}
                  type="password"
                  placeholder={credentialsSet[field.key] ? '••••••••' : ''}
                  value={credentialInputs[field.key] ?? ''}
                  onChange={(event) => setCredentialInputs({ ...credentialInputs, [field.key]: event.target.value })}
                />
              </div>
            ))}
            <div className="flex justify-end">
              <Button type="button" disabled={savingCredentials} onClick={handleSaveCredentials}>
                {savingCredentials ? 'Guardando…' : 'Guardar credenciales'}
              </Button>
            </div>
          </CardContent>
        </Card>
      )}
    </div>
  )
}

/**
 * V47. El calendario del método: qué días se pueden elegir en el checkout. Los feriados y las vacaciones no van aquí: se cierran
 * una vez para todos los métodos, en «Métodos de envío».
 */
function DeliveryDateCard({ form, setForm }: { form: FormState; setForm: (form: FormState) => void }) {
  const pickup = form.type === 'pickup'

  function toggleWeekday(day: Weekday, checked: boolean) {
    setForm({
      ...form,
      deliveryWeekdays: checked ? [...form.deliveryWeekdays, day] : form.deliveryWeekdays.filter((other) => other !== day),
    })
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle>{pickup ? 'Día de retiro' : 'Día de entrega'}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <div className="flex items-center justify-between gap-3 rounded-md border px-3 py-2">
          <Label htmlFor="deliveryDateEnabled">
            {pickup ? 'El comprador elige el día en que retira' : 'El comprador elige el día en que lo recibe'}
          </Label>
          <Switch
            id="deliveryDateEnabled"
            checked={form.deliveryDateEnabled}
            onCheckedChange={(checked) => setForm({ ...form, deliveryDateEnabled: checked })}
          />
        </div>
        {form.deliveryDateEnabled && (
          <>
            <fieldset className="flex flex-col gap-2">
              <legend className="mb-2 text-sm font-medium">{pickup ? 'Días en que se retira' : 'Días en que entregas'}</legend>
              <div className="flex flex-wrap gap-x-4 gap-y-2">
                {WEEKDAYS.map((day) => (
                  <label key={day.value} className="flex items-center gap-2 text-sm">
                    <input
                      type="checkbox"
                      checked={form.deliveryWeekdays.includes(day.value)}
                      onChange={(event) => toggleWeekday(day.value, event.target.checked)}
                    />
                    {day.label}
                  </label>
                ))}
              </div>
            </fieldset>
            <div className="grid gap-4 sm:grid-cols-3">
              <div className="flex flex-col gap-2">
                <Label htmlFor="deliveryLeadDays">Días de preparación</Label>
                <Input
                  id="deliveryLeadDays"
                  type="number"
                  min={0}
                  max={60}
                  value={form.deliveryLeadDays}
                  aria-describedby="deliveryLeadDays-hint"
                  onChange={(event) => setForm({ ...form, deliveryLeadDays: event.target.value })}
                />
                <p id="deliveryLeadDays-hint" className="text-xs text-muted-foreground">
                  Días corridos desde la compra. Con 0 se puede elegir hoy.
                </p>
              </div>
              <div className="flex flex-col gap-2">
                <Label htmlFor="deliveryCutoffTime">Hora de corte (opcional)</Label>
                <Input
                  id="deliveryCutoffTime"
                  type="time"
                  value={form.deliveryCutoffTime}
                  aria-describedby="deliveryCutoffTime-hint"
                  onChange={(event) => setForm({ ...form, deliveryCutoffTime: event.target.value })}
                />
                <p id="deliveryCutoffTime-hint" className="text-xs text-muted-foreground">
                  Desde esta hora (de Chile), la preparación se cuenta desde mañana.
                </p>
              </div>
              <div className="flex flex-col gap-2">
                <Label htmlFor="deliveryWindowDays">Días adelante</Label>
                <Input
                  id="deliveryWindowDays"
                  type="number"
                  min={1}
                  max={180}
                  value={form.deliveryWindowDays}
                  aria-describedby="deliveryWindowDays-hint"
                  onChange={(event) => setForm({ ...form, deliveryWindowDays: event.target.value })}
                />
                <p id="deliveryWindowDays-hint" className="text-xs text-muted-foreground">
                  Hasta cuántos días desde hoy se puede elegir.
                </p>
              </div>
            </div>
            <p className="text-sm text-muted-foreground">
              Los feriados y las vacaciones se cierran una sola vez para todos los métodos, en «Métodos de envío».
            </p>
          </>
        )}
      </CardContent>
    </Card>
  )
}
