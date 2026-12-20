import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { toast } from 'sonner'
import { Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import LoadFailed from '@/admin/components/LoadFailed'
import adminApi from '@/admin/services/adminApi'
import type { DeliveryClosedDate } from '@/admin/types/admin'
import { formatDeliveryDate } from '@/utils/deliveryDate'

/**
 * V47. Los días en que la tienda no entrega ni atiende retiros: feriados y vacaciones. Valen para todos los métodos que piden el
 * día. Las órdenes que ya eligieron uno de esos días no cambian: se encuentran filtrando por el día en «Órdenes».
 */
export default function ClosedDatesCard() {
  const [dates, setDates] = useState<DeliveryClosedDate[] | null>(null)
  const [failed, setFailed] = useState(false)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)
  const [newDate, setNewDate] = useState('')
  const [saving, setSaving] = useState(false)

  useEffect(() => {
    adminApi.shippingClosedDates
      .list()
      .then(setDates)
      .catch(() => {
        toast.error('No se pudieron cargar los días sin entregas')
        setFailed(true)
      })
  }, [attempt])

  function retry() {
    setFailed(false)
    setAttempt((count) => count + 1)
  }

  async function handleAdd(event: FormEvent) {
    event.preventDefault()
    if (!newDate) return
    setSaving(true)
    try {
      const added = await adminApi.shippingClosedDates.create(newDate)
      // Sin la lista cargada no se agrega: se vería como el único.
      setDates((prev) => prev && [...prev, added].sort((a, b) => a.date.localeCompare(b.date)))
      setNewDate('')
      toast.success('Día cerrado')
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo cerrar el día')
    } finally {
      setSaving(false)
    }
  }

  async function handleRemove(closed: DeliveryClosedDate) {
    try {
      await adminApi.shippingClosedDates.delete(closed.id)
      setDates((prev) => prev && prev.filter((other) => other.id !== closed.id))
      toast.success('Día abierto de nuevo')
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo quitar el día')
    }
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle>
          <h2>Días sin entregas ni retiros</h2>
        </CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <p className="text-sm text-muted-foreground">
          Feriados y vacaciones. El checkout no los ofrece en ningún método que pida el día. Las órdenes que ya eligieron uno no
          cambian: búscalas filtrando por ese día en «Órdenes».
        </p>
        <form className="flex flex-wrap items-end gap-2" onSubmit={handleAdd}>
          <div className="flex flex-col gap-2">
            <Label htmlFor="closedDate">Día</Label>
            <Input
              id="closedDate"
              type="date"
              required
              value={newDate}
              onChange={(event) => setNewDate(event.target.value)}
              className="w-auto"
            />
          </div>
          <Button type="submit" disabled={saving || !newDate}>
            {saving ? 'Guardando…' : 'Cerrar este día'}
          </Button>
        </form>
        {failed ? (
          <LoadFailed message="No se pudieron cargar los días sin entregas." onRetry={retry} />
        ) : dates === null ? (
          <p className="text-sm text-muted-foreground">Cargando…</p>
        ) : dates.length === 0 ? (
          <p className="text-sm text-muted-foreground">No hay días cerrados desde hoy.</p>
        ) : (
          <ul className="flex flex-col divide-y rounded-md border" aria-label="Días cerrados">
            {dates.map((closed) => {
              const label = formatDeliveryDate(closed.date, true)
              return (
                <li key={closed.id} className="flex items-center justify-between gap-2 px-3 py-2 text-sm">
                  <span className="first-letter:uppercase">{label}</span>
                  <Button variant="ghost" size="icon" aria-label={`Quitar ${label}`} onClick={() => handleRemove(closed)}>
                    <Trash2 className="size-4 text-destructive" />
                  </Button>
                </li>
              )
            })}
          </ul>
        )}
      </CardContent>
    </Card>
  )
}
