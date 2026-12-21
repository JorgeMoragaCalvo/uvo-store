import { useEffect, useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import adminApi from '@/admin/services/adminApi'
import { hasPermission, useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import type { MailPlan, SmtpSecurity, StoreMail, StoreMailMode, StoreMailUpdate } from '@/admin/types/admin'

const MODES: Array<{ value: StoreMailMode; label: string; description: string }> = [
  {
    value: 'OWN_SMTP',
    label: 'Mi propio servidor de correo (SMTP)',
    description: 'Los correos salen desde tu cuenta de correo (Google Workspace, Microsoft 365, tu hosting…).',
  },
  {
    value: 'PLATFORM',
    label: 'Servicio de correo de la plataforma',
    description: 'Contratas un plan mensual y nosotros enviamos los correos por ti.',
  },
  {
    value: 'NONE',
    label: 'Sin servicio de correo',
    description: 'Tus compradores no reciben correos de la tienda.',
  },
]

const SECURITY: Array<{ value: SmtpSecurity; label: string }> = [
  { value: 'STARTTLS', label: 'STARTTLS (puerto 587)' },
  { value: 'SSL', label: 'SSL/TLS (puerto 465)' },
]

function money(value: number) {
  return new Intl.NumberFormat('es-CL', { style: 'currency', currency: 'CLP' }).format(value)
}

function toForm(dto: StoreMail): StoreMailUpdate {
  return {
    mode: dto.mode,
    smtpHost: dto.smtpHost ?? '',
    smtpPort: dto.smtpPort ?? 587,
    smtpSecurity: dto.smtpSecurity ?? 'STARTTLS',
    smtpUsername: dto.smtpUsername ?? '',
    smtpPassword: '',
    fromEmail: dto.fromEmail ?? '',
    fromName: dto.fromName ?? '',
    replyTo: dto.replyTo ?? '',
    sendSaleDocument: dto.sendSaleDocument,
  }
}

function errorMessage(err: unknown, fallback: string) {
  return (err as { message?: string })?.message ?? fallback
}

/**
 * V56. Con qué servicio escribe la tienda a sus compradores: el pedido recibido, el pago confirmado y la boleta con su
 * PDF. Por defecto ninguno: la tienda configura su propio SMTP o contrata un plan del servicio de la plataforma.
 */
export default function MailSettings() {
  const user = useAdminAuthStore((state) => state.user)
  const canManage = hasPermission(user, 'settings.manage')
  const [mail, setMail] = useState<StoreMail | null>(null)
  const [form, setForm] = useState<StoreMailUpdate | null>(null)
  const [saving, setSaving] = useState(false)
  const [testing, setTesting] = useState(false)
  const [contracting, setContracting] = useState<number | null>(null)

  function apply(dto: StoreMail) {
    setMail(dto)
    setForm(toForm(dto))
  }

  useEffect(() => {
    adminApi.mail
      .get()
      .then(apply)
      .catch(() => toast.error('No se pudo cargar la configuración de correo'))
  }, [])

  if (!mail || !form) return null

  function set<K extends keyof StoreMailUpdate>(key: K, value: StoreMailUpdate[K]) {
    setForm((prev) => (prev ? { ...prev, [key]: value } : prev))
  }

  async function handleSave() {
    if (!form) return
    setSaving(true)
    try {
      apply(await adminApi.mail.update(form))
      toast.success('Configuración de correo guardada')
    } catch (err) {
      toast.error(errorMessage(err, 'No se pudo guardar la configuración de correo'))
    } finally {
      setSaving(false)
    }
  }

  async function handleTest() {
    setTesting(true)
    try {
      const result = await adminApi.mail.test()
      if (result.sent) toast.success(result.message)
      else toast.error(result.message)
    } catch (err) {
      toast.error(errorMessage(err, 'No se pudo enviar el correo de prueba'))
    } finally {
      setTesting(false)
    }
  }

  async function handleContract(plan: MailPlan) {
    const ok = window.confirm(
      `¿Contratar el plan ${plan.name}: ${plan.monthlyQuota.toLocaleString('es-CL')} correos al mes por ` +
        `${money(plan.monthlyPrice)} mensuales? Tus correos pasarán a salir por el servicio de la plataforma.`,
    )
    if (!ok) return
    setContracting(plan.id)
    try {
      apply(await adminApi.mail.contract(plan.id))
      toast.success(`Contrataste el plan ${plan.name}`)
    } catch (err) {
      toast.error(errorMessage(err, 'No se pudo contratar el plan'))
    } finally {
      setContracting(null)
    }
  }

  async function handleCancel() {
    if (!window.confirm('¿Cancelar el plan? Seguirá enviando hasta el fin de este mes.')) return
    try {
      apply(await adminApi.mail.cancel())
      toast.success('Plan cancelado: sigue vigente hasta fin de mes')
    } catch (err) {
      toast.error(errorMessage(err, 'No se pudo cancelar el plan'))
    }
  }

  const text = (id: keyof StoreMailUpdate, label: string, type = 'text', placeholder?: string) => (
    <div className="flex flex-col gap-2">
      <Label htmlFor={`mail-${id}`}>{label}</Label>
      <Input
        id={`mail-${id}`}
        type={type}
        value={String(form[id] ?? '')}
        placeholder={placeholder}
        disabled={!canManage}
        onChange={(event) => set(id, event.target.value as never)}
      />
    </div>
  )

  const subscription = mail.subscription
  // «Sin cifrar» solo existe con el relay local del backend (desarrollo y E2E).
  const securityOptions: Array<{ value: SmtpSecurity; label: string }> = mail.localRelayAllowed
    ? [...SECURITY, { value: 'NONE', label: 'Sin cifrar (solo pruebas)' }]
    : SECURITY
  const savedMode = mail.mode
  // V65. Sin servicio propio, la tienda usa el correo gratuito de la plataforma si está disponible para ella.
  const free = mail.freeService
  const freeAvailable = free?.available === true
  const count = (value: number) => value.toLocaleString('es-CL')
  const modes = MODES.map((mode) =>
    mode.value === 'NONE' && freeAvailable
      ? {
          ...mode,
          label: 'Servicio gratuito de la plataforma',
          description:
            `Sin costo mientras la plataforma lo ofrezca: hasta ${count(free.monthlyLimit)} correos al mes. ` +
            'Responden al correo de contacto de tu tienda.',
        }
      : mode,
  )

  return (
    <div className="flex flex-col gap-6">
      <div>
        <h1 className="text-2xl font-semibold">Correo</h1>
        <p className="text-sm text-muted-foreground">
          Los correos que tu tienda envía a tus compradores: pedido recibido, pago confirmado y la boleta con su PDF.
        </p>
      </div>

      {savedMode === 'NONE' && !freeAvailable && (
        <div role="alert" className="rounded-lg border border-amber-300 bg-amber-50 p-4 text-sm text-amber-900">
          {free?.excluded
            ? 'La plataforma desactivó el servicio de correo gratuito para tu tienda. '
            : 'Tu tienda no tiene servicio de correo. '}
          Tus compradores no reciben el aviso del pedido, la confirmación del pago ni la boleta. Configura tu propio
          servidor o contrata un plan de la plataforma.
        </div>
      )}

      {savedMode === 'NONE' && freeAvailable && free.limitReached && (
        <div role="alert" className="rounded-lg border border-amber-300 bg-amber-50 p-4 text-sm text-amber-900">
          Llegaste al límite de {count(free.monthlyLimit)} correos gratuitos de este mes: los correos que siguen
          quedan en «Envíos fallidos» hasta el mes siguiente. Para no esperar, configura tu propio servidor o contrata
          un plan.
        </div>
      )}

      {savedMode === 'NONE' && freeAvailable && !free.limitReached && (
        <div className="rounded-lg border bg-muted/40 p-4 text-sm">
          Tus correos salen por el servicio gratuito de la plataforma. Este mes ({mail.period}):{' '}
          {count(free.usedThisMonth)} de {count(free.monthlyLimit)} correos.
        </div>
      )}

      <Card>
        <CardHeader>
          <CardTitle>Cómo se envían tus correos</CardTitle>
          <CardDescription>Elige el servicio y guarda. Puedes probarlo enviándote un correo.</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-6">
          <fieldset className="flex flex-col gap-3" disabled={!canManage}>
            <legend className="sr-only">Servicio de correo</legend>
            {modes.map((mode) => (
              <label key={mode.value} className="flex items-start gap-3 rounded-lg border p-3">
                <input
                  type="radio"
                  name="mail-mode"
                  value={mode.value}
                  checked={form.mode === mode.value}
                  onChange={() => set('mode', mode.value)}
                  className="mt-1"
                />
                <span>
                  <span className="block font-medium">{mode.label}</span>
                  <span className="block text-sm text-muted-foreground">{mode.description}</span>
                </span>
              </label>
            ))}
          </fieldset>

          {form.mode === 'OWN_SMTP' && (
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              {text('smtpHost', 'Servidor SMTP', 'text', 'smtp.tudominio.cl')}
              <div className="flex flex-col gap-2">
                <Label htmlFor="mail-smtpPort">Puerto</Label>
                <Input
                  id="mail-smtpPort"
                  type="number"
                  value={form.smtpPort ?? ''}
                  disabled={!canManage}
                  onChange={(event) => set('smtpPort', event.target.value ? Number(event.target.value) : null)}
                />
              </div>
              <div className="flex flex-col gap-2">
                <Label htmlFor="mail-smtpSecurity">Seguridad</Label>
                <select
                  id="mail-smtpSecurity"
                  value={form.smtpSecurity ?? 'STARTTLS'}
                  disabled={!canManage}
                  onChange={(event) => set('smtpSecurity', event.target.value as SmtpSecurity)}
                  className="h-8 rounded-lg border border-input bg-transparent px-2.5 text-sm"
                >
                  {securityOptions.map((option) => (
                    <option key={option.value} value={option.value}>
                      {option.label}
                    </option>
                  ))}
                </select>
              </div>
              {text('smtpUsername', 'Usuario')}
              {text(
                'smtpPassword',
                'Contraseña',
                'password',
                mail.smtpPasswordSet ? 'Guardada (escribe otra para cambiarla)' : undefined,
              )}
              {text('fromEmail', 'Enviar desde (correo)', 'email', 'ventas@tudominio.cl')}
            </div>
          )}

          {form.mode !== 'NONE' && (
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              {text('fromName', 'Nombre que ve el comprador', 'text', 'El nombre de tu tienda')}
              {text('replyTo', 'Responder a', 'email', 'contacto@tudominio.cl')}
              {form.mode === 'PLATFORM' && text('fromEmail', 'Tu correo de contacto', 'email')}
            </div>
          )}

          <div className="flex items-center justify-between gap-4 rounded-lg border p-3">
            <div>
              <Label htmlFor="mail-sendSaleDocument">Enviar la boleta al comprador</Label>
              <p className="text-sm text-muted-foreground">
                Cuando el POS emite la boleta de una venta web, se la mandamos al comprador con el PDF adjunto.
              </p>
            </div>
            <Switch
              id="mail-sendSaleDocument"
              checked={form.sendSaleDocument}
              disabled={!canManage}
              onCheckedChange={(v) => set('sendSaleDocument', v)}
            />
          </div>

          {canManage && (
            <div className="flex flex-wrap gap-2">
              <Button onClick={handleSave} disabled={saving}>
                {saving ? 'Guardando…' : 'Guardar'}
              </Button>
              <Button variant="outline" onClick={handleTest} disabled={testing || (savedMode === 'NONE' && !freeAvailable)}>
                {testing ? 'Enviando…' : 'Enviarme un correo de prueba'}
              </Button>
            </div>
          )}
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>Servicio de correo de la plataforma</CardTitle>
          <CardDescription>
            Un plan mensual con una cantidad de correos. Si se agota, los correos del mes quedan en «Envíos fallidos»
            hasta que cambies de plan o empiece el mes siguiente.
          </CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          {subscription ? (
            <div className="rounded-lg border p-4 text-sm">
              <p className="font-medium">
                Plan {subscription.planName}: {money(subscription.monthlyPrice)} al mes
              </p>
              <p>
                Este mes ({mail.period}): {mail.usedThisMonth.toLocaleString('es-CL')} de{' '}
                {subscription.monthlyQuota.toLocaleString('es-CL')} correos
              </p>
              {subscription.status === 'CANCELLED' && subscription.endsAt && (
                <p className="text-muted-foreground">
                  Cancelado: vigente hasta el {new Date(subscription.endsAt).toLocaleDateString('es-CL')}
                </p>
              )}
              {mail.senderDomain && (
                <p className="text-muted-foreground">Tus correos salen firmados por {mail.senderDomain}.</p>
              )}
              {canManage && subscription.status === 'ACTIVE' && (
                <Button variant="outline" size="sm" className="mt-3" onClick={handleCancel}>
                  Cancelar al fin de mes
                </Button>
              )}
            </div>
          ) : (
            <p className="text-sm text-muted-foreground">No tienes un plan contratado.</p>
          )}

          {mail.plans.length === 0 ? (
            <p className="text-sm text-muted-foreground">La plataforma todavía no ofrece planes de correo.</p>
          ) : (
            <ul className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
              {mail.plans.map((plan) => {
                const current = subscription?.status === 'ACTIVE' && subscription.planId === plan.id
                return (
                  <li key={plan.id} className="flex flex-col gap-2 rounded-lg border p-4">
                    <span className="font-medium">{plan.name}</span>
                    <span className="text-sm">{plan.monthlyQuota.toLocaleString('es-CL')} correos al mes</span>
                    <span className="text-lg font-semibold">{money(plan.monthlyPrice)}/mes</span>
                    {current ? (
                      <span className="text-sm text-muted-foreground">Tu plan actual</span>
                    ) : (
                      canManage && (
                        <Button
                          size="sm"
                          onClick={() => handleContract(plan)}
                          disabled={contracting !== null}
                          aria-label={`Contratar el plan ${plan.name}`}
                        >
                          {contracting === plan.id ? 'Contratando…' : 'Contratar'}
                        </Button>
                      )
                    )}
                  </li>
                )
              })}
            </ul>
          )}
        </CardContent>
      </Card>
    </div>
  )
}
