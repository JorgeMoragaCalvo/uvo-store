import { useState } from 'react'
import type { FormEvent } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import adminApi from '@/admin/services/adminApi'
import type { PosOwnershipDto, PosStockReason } from '@/admin/types/admin'

const REASONS: { value: PosStockReason; label: string }[] = [
  { value: 'MERMA', label: 'Merma (roto, vencido, perdido)' },
  { value: 'RECUENTO', label: 'Recuento (contaste y no cuadra)' },
  { value: 'DEVOLUCION', label: 'Devolución' },
  { value: 'OTRO', label: 'Otro' },
]

interface Props {
  productId: number
  // Una variante vinculada: el ajuste es sobre su Producto del POS.
  variationId?: number
  title?: string
  stock: number
  open: boolean
  onOpenChange: (open: boolean) => void
  onDone: (ownership: PosOwnershipDto) => void
}

/**
 * F4 (S6, contrato v2 §7). Ajustar el stock de un producto del POS: la tienda manda un movimiento con motivo, nunca un
 * saldo, y el stock nuevo llega cuando UvoPOS lo confirma. Un recuento lleva la versión del producto: si cambió después
 * de contar, el POS lo rechaza y hay que volver a contar.
 */
export default function PosStockAdjustDialog({ productId, variationId, title, stock, open, onOpenChange, onDone }: Props) {
  const [direction, setDirection] = useState<'add' | 'remove'>('remove')
  const [units, setUnits] = useState('1')
  const [reason, setReason] = useState<PosStockReason>('MERMA')
  const [note, setNote] = useState('')
  const [saving, setSaving] = useState(false)

  const amount = Number(units)
  const delta = direction === 'add' ? amount : -amount
  const invalid =
    !Number.isInteger(amount) || amount <= 0 || (reason === 'OTRO' && !note.trim()) || stock + delta < 0

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    if (invalid) return
    setSaving(true)
    try {
      onDone(
        variationId
          ? await adminApi.pos.adjustVariantStock(productId, variationId, delta, reason, note.trim())
          : await adminApi.products.adjustPosStock(productId, delta, reason, note.trim()),
      )
      toast.success('Ajuste enviado a UvoPOS')
      onOpenChange(false)
    } catch (err) {
      toast.error((err as { message?: string })?.message ?? 'No se pudo enviar el ajuste')
    } finally {
      setSaving(false)
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent>
        <form onSubmit={handleSubmit} className="flex flex-col gap-4">
          <DialogHeader>
            <DialogTitle>{title ?? 'Ajustar stock'}</DialogTitle>
            <DialogDescription>
              El stock lo lleva UvoPOS. El ajuste queda en su kardex y el stock nuevo se ve aquí cuando el POS lo confirma.
              Stock actual: {stock}.
            </DialogDescription>
          </DialogHeader>
          <fieldset className="flex gap-4 text-sm">
            <legend className="sr-only">Sentido del ajuste</legend>
            <label className="flex items-center gap-2">
              <input type="radio" name="pos-stock-direction" checked={direction === 'remove'} onChange={() => setDirection('remove')} />
              Restar
            </label>
            <label className="flex items-center gap-2">
              <input type="radio" name="pos-stock-direction" checked={direction === 'add'} onChange={() => setDirection('add')} />
              Sumar
            </label>
          </fieldset>
          <div className="flex flex-col gap-2">
            <Label htmlFor="pos-stock-units">Unidades</Label>
            <Input
              id="pos-stock-units"
              type="number"
              min="1"
              step="1"
              value={units}
              onChange={(event) => setUnits(event.target.value)}
            />
            {stock + delta < 0 && <p className="text-xs text-red-700">Dejaría el stock en negativo.</p>}
          </div>
          <div className="flex flex-col gap-2">
            <Label htmlFor="pos-stock-reason">Motivo</Label>
            <select
              id="pos-stock-reason"
              className="h-9 rounded-md border px-2 text-sm"
              value={reason}
              onChange={(event) => setReason(event.target.value as PosStockReason)}
            >
              {REASONS.map((r) => (
                <option key={r.value} value={r.value}>
                  {r.label}
                </option>
              ))}
            </select>
          </div>
          <div className="flex flex-col gap-2">
            <Label htmlFor="pos-stock-note">Nota{reason === 'OTRO' ? '' : ' (opcional)'}</Label>
            <Input
              id="pos-stock-note"
              maxLength={200}
              value={note}
              onChange={(event) => setNote(event.target.value)}
            />
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>
              Cancelar
            </Button>
            <Button type="submit" disabled={saving || invalid}>
              Enviar ajuste
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}
