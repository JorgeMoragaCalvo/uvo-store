import { useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import adminApi from '@/admin/services/adminApi'
import type { PosCommandValue, PosOwnershipDto, PosPendingCommand } from '@/admin/types/admin'
import { formatCurrency } from '@/utils/currency'

// F4 (S3). Los campos que viajan a UvoPOS, con su nombre en el panel.
const FIELD_LABELS: Record<string, string> = {
  name: 'Nombre',
  sku: 'SKU',
  price: 'Precio',
  delta: 'Ajuste',
  reason: 'Motivo',
  note: 'Nota',
  initial_stock: 'Stock inicial',
  published: 'Publicado',
  category_id: 'Categoría del POS',
}

const REASON_LABELS: Record<string, string> = {
  MERMA: 'Merma',
  RECUENTO: 'Recuento',
  DEVOLUCION: 'Devolución',
  OTRO: 'Otro',
}

const PENDING_TITLE: Record<string, string> = {
  PRODUCT_EDIT: 'Pendiente de sincronizar con UvoPOS',
  PRODUCT_CREATE: 'Creándose en UvoPOS',
  STOCK_ADJUST: 'Ajuste de stock enviado a UvoPOS',
  CATEGORY_CREATE: 'Creándose en UvoPOS',
  PRODUCT_DISCONTINUE: 'Baja enviada a UvoPOS',
  PRODUCT_REACTIVATE: 'Reactivación enviada a UvoPOS',
}

function label(field: string): string {
  return FIELD_LABELS[field] ?? field
}

function show(field: string, value: PosCommandValue): string {
  if (value == null || value === '') return '—'
  if (field === 'price') return formatCurrency(Number(value))
  if (field === 'reason') return REASON_LABELS[String(value)] ?? String(value)
  if (field === 'delta') return Number(value) > 0 ? `+${value} unidades` : `${value} unidades`
  if (field === 'published') return value ? 'sí' : 'no'
  return String(value)
}

function changeList(command: PosPendingCommand): string {
  return Object.entries(command.changes)
    .map(([field, value]) => `${label(field)}: ${show(field, value)}`)
    .join(' · ')
}

interface Props {
  productId: number
  command: PosPendingCommand
  // Lo que respondió el backend tras resolver o descartar: el formulario recarga el producto con ello.
  onChange: (ownership: PosOwnershipDto) => void
}

/**
 * F4 (S3, plan §3.2). El cambio de nombre, SKU o precio que está esperando a UvoPOS. Pendiente: avisa que la tienda
 * sigue mostrando el valor confirmado. Rechazado: el motivo y «Descartar». En conflicto: por cada campo que el POS
 * cambió entretanto, «Tu cambio» frente a «Cambio del POS»; nunca se elige en silencio.
 */
export default function PosCommandStatus({ productId, command, onChange }: Props) {
  const [choices, setChoices] = useState<Record<string, 'mine' | 'theirs'>>({})
  const [busy, setBusy] = useState(false)

  async function run(action: () => Promise<PosOwnershipDto>, success: string) {
    setBusy(true)
    try {
      onChange(await action())
      toast.success(success)
    } catch (err) {
      toast.error((err as { message?: string })?.message ?? 'No se pudo completar la acción')
    } finally {
      setBusy(false)
    }
  }

  if (command.status === 'PENDING') {
    return (
      <div role="status" className="rounded-md border border-amber-300 bg-amber-50 p-3 text-sm">
        <p className="font-medium">{PENDING_TITLE[command.kind ?? 'PRODUCT_EDIT']}</p>
        <p className="text-muted-foreground">
          {changeList(command)}. La tienda sigue mostrando el valor anterior hasta que el POS lo confirme.
        </p>
        {command.sendFailed && (
          <p className="mt-1 text-red-700">
            No se pudo enviar a UvoPOS. Reintenta desde «Envíos fallidos» cuando la conexión vuelva.
          </p>
        )}
      </div>
    )
  }

  if (command.status === 'REJECTED') {
    return (
      <div role="alert" className="rounded-md border border-red-300 bg-red-50 p-3 text-sm">
        <p className="font-medium">UvoPOS rechazó el cambio</p>
        <p className="text-muted-foreground">{changeList(command)}</p>
        {command.error && <p className="mt-1">{command.error}</p>}
        <p className="mt-1 text-muted-foreground">Corrige el valor y vuelve a guardar, o descarta el cambio.</p>
        <Button
          type="button"
          variant="outline"
          size="sm"
          className="mt-2"
          disabled={busy}
          onClick={() => run(() => adminApi.products.discardPosCommand(productId, command.id), 'Cambio descartado')}
        >
          Descartar
        </Button>
      </div>
    )
  }

  const fields = Object.entries(command.conflict?.fields ?? {})
  const complete = fields.every(([field]) => choices[field])
  return (
    <Card className="border-red-300">
      <CardHeader>
        <CardTitle>Conflicto con UvoPOS</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4 text-sm">
        <p className="text-muted-foreground">
          Mientras editabas, el producto cambió en el POS. Elige qué valor se queda en cada campo.
        </p>
        {fields.map(([field, values]) => (
          <fieldset key={field} className="flex flex-col gap-2">
            <legend className="font-medium">{label(field)}</legend>
            <p className="text-xs text-muted-foreground">Antes: {show(field, values.base)}</p>
            <label className="flex items-center gap-2">
              <input
                type="radio"
                name={`pos-conflict-${field}`}
                checked={choices[field] === 'mine'}
                onChange={() => setChoices({ ...choices, [field]: 'mine' })}
              />
              Tu cambio: {show(field, values.mine)}
            </label>
            <label className="flex items-center gap-2">
              <input
                type="radio"
                name={`pos-conflict-${field}`}
                checked={choices[field] === 'theirs'}
                onChange={() => setChoices({ ...choices, [field]: 'theirs' })}
              />
              Cambio del POS: {show(field, values.theirs)}
            </label>
          </fieldset>
        ))}
        {Object.keys(command.conflict?.pending ?? {}).length > 0 && (
          <p className="text-muted-foreground">
            También se enviará lo que no chocó:{' '}
            {Object.entries(command.conflict?.pending ?? {})
              .map(([field, value]) => `${label(field)}: ${show(field, value)}`)
              .join(' · ')}
            .
          </p>
        )}
        <div className="flex gap-2">
          <Button
            type="button"
            disabled={busy || !complete}
            onClick={() =>
              run(() => adminApi.products.resolvePosCommand(productId, command.id, choices), 'Conflicto resuelto')
            }
          >
            Aplicar elección
          </Button>
          <Button
            type="button"
            variant="outline"
            disabled={busy}
            onClick={() => run(() => adminApi.products.discardPosCommand(productId, command.id), 'Cambio descartado')}
          >
            Quedarme con lo del POS
          </Button>
        </div>
      </CardContent>
    </Card>
  )
}
