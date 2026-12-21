import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { toast } from 'sonner'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import PosStockAdjustDialog from '@/admin/pages/products/PosStockAdjustDialog'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import adminApi from '@/admin/services/adminApi'
import type {
  PosOwnershipDto,
  PosVariantCommandCapabilities,
  ProductVariationDto,
} from '@/admin/types/admin'

// IMP-08. El contrato con UvoPOS (§4): el POS no tiene variantes, cada una es un Producto suyo, y la agrupación es de
// la tienda. Aquí se escribe a mano qué Producto del POS es cada variante (decisión del usuario). Una vez vinculada,
// su SKU, su precio y su stock son del POS: el backend no deja cambiarlos y la venta manda ese id.
//
// Etapa 1 por rubro: los vínculos los carga el editor de variantes y los recibe aquí (`links`), porque también
// decide qué campos de la tabla se bloquean. Al vincular o desvincular, `onLinksChange` le avisa.
//
// F4: con una conexión v2 y el permiso, el SKU y el precio de una variante vinculada se piden al POS desde aquí (por
// edición) y su stock por ajuste con motivo; la variante cambia cuando el POS lo confirma, y `onCommand` le pasa al
// formulario el estado del producto para que muestre el cambio pendiente.
export default function PosVariantLinks({
  productId,
  variations,
  links,
  onLinksChange,
  labelOf,
  onCommand,
}: {
  productId: number
  variations: ProductVariationDto[]
  links: Record<number, number>
  onLinksChange: (links: Record<number, number>) => void
  labelOf?: (variation: ProductVariationDto) => string
  onCommand?: (ownership: PosOwnershipDto) => void
}) {
  const [drafts, setDrafts] = useState<Record<number, string>>({})
  const [busy, setBusy] = useState<number | null>(null)
  const [capabilities, setCapabilities] = useState<Record<number, PosVariantCommandCapabilities>>({})
  const [editing, setEditing] = useState<ProductVariationDto | null>(null)
  const [adjusting, setAdjusting] = useState<ProductVariationDto | null>(null)
  const [editSku, setEditSku] = useState('')
  const [editPrice, setEditPrice] = useState('')

  useEffect(() => {
    adminApi.pos
      .variantCommands(productId)
      .then((list) => setCapabilities(Object.fromEntries(list.map((c) => [c.variationId, c]))))
      .catch(() => setCapabilities({}))
  }, [productId])

  function openEdit(variation: ProductVariationDto) {
    setEditSku(variation.sku)
    setEditPrice(String(variation.price))
    setEditing(variation)
  }

  async function submitEdit(event: FormEvent) {
    event.preventDefault()
    if (!editing) return
    const price = Number(editPrice)
    if (!editSku.trim() || !Number.isInteger(price) || price < 0) {
      toast.error('Escribe un SKU y un precio entero en pesos')
      return
    }
    setBusy(editing.id)
    try {
      const ownership = await adminApi.pos.editVariant(productId, editing.id, editSku.trim(), price)
      onCommand?.(ownership)
      toast.success('Cambio enviado a UvoPOS')
      setEditing(null)
    } catch (err) {
      toast.error((err as { message?: string })?.message ?? 'No se pudo enviar el cambio')
    } finally {
      setBusy(null)
    }
  }

  async function link(variationId: number) {
    const value = Number((drafts[variationId] ?? '').trim())
    if (!Number.isInteger(value) || value <= 0) {
      toast.error('Escribe el id numérico del Producto del POS')
      return
    }
    setBusy(variationId)
    try {
      const saved = await adminApi.pos.linkVariant(productId, variationId, value)
      onLinksChange({ ...links, [variationId]: saved.posProductId })
      setDrafts((prev) => ({ ...prev, [variationId]: '' }))
      toast.success('Variante vinculada a UvoPOS')
    } catch (err) {
      toast.error((err as { message?: string })?.message ?? 'No se pudo vincular la variante')
    } finally {
      setBusy(null)
    }
  }

  async function unlink(variationId: number) {
    setBusy(variationId)
    try {
      await adminApi.pos.unlinkVariant(productId, variationId)
      const next = { ...links }
      delete next[variationId]
      onLinksChange(next)
      toast.success('Variante desvinculada')
    } catch (err) {
      toast.error((err as { message?: string })?.message ?? 'No se pudo desvincular la variante')
    } finally {
      setBusy(null)
    }
  }

  if (variations.length === 0) return null

  return (
    <Card>
      <CardContent className="flex flex-col gap-4 pt-6">
        <div className="flex flex-col gap-1">
          <p className="text-sm font-medium">Variantes en UvoPOS</p>
          <p className="text-sm text-muted-foreground">
            En el POS cada variante es un producto aparte. Escribe su id para vincularla: desde ahí su SKU, su precio
            y su stock los gestiona el POS.
          </p>
        </div>
        <ul className="flex flex-col gap-3">
          {variations.map((variation) => {
            const linked = links[variation.id]
            const label = labelOf?.(variation) || Object.values(variation.attributes ?? {}).join(' / ') || variation.sku
            const inputId = `pos-link-${variation.id}`
            return (
              <li key={variation.id} className="flex flex-col gap-2 rounded-md border p-3 sm:flex-row sm:items-end">
                <div className="flex flex-1 flex-col gap-1">
                  <Label htmlFor={inputId}>
                    {label} <span className="text-xs text-muted-foreground">({variation.sku})</span>
                  </Label>
                  {linked ? (
                    <p className="text-sm">Producto del POS {linked}</p>
                  ) : (
                    <Input
                      id={inputId}
                      inputMode="numeric"
                      placeholder="Id del Producto del POS"
                      value={drafts[variation.id] ?? ''}
                      onChange={(e) => setDrafts((prev) => ({ ...prev, [variation.id]: e.target.value }))}
                    />
                  )}
                </div>
                {linked ? (
                  <div className="flex flex-wrap gap-2">
                    {capabilities[variation.id]?.canEdit && (
                      <Button type="button" variant="outline" disabled={busy === variation.id}
                        onClick={() => openEdit(variation)}>
                        Editar en UvoPOS
                      </Button>
                    )}
                    {capabilities[variation.id]?.canAdjustStock && (
                      <Button type="button" variant="outline" disabled={busy === variation.id}
                        onClick={() => setAdjusting(variation)}>
                        Ajustar stock
                      </Button>
                    )}
                    <Button type="button" variant="outline" disabled={busy === variation.id}
                      onClick={() => unlink(variation.id)}>
                      Desvincular
                    </Button>
                  </div>
                ) : (
                  <Button type="button" disabled={busy === variation.id} onClick={() => link(variation.id)}>
                    Vincular
                  </Button>
                )}
              </li>
            )
          })}
        </ul>
      </CardContent>
      <Dialog open={editing !== null} onOpenChange={(open) => !open && setEditing(null)}>
        <DialogContent>
          <form onSubmit={submitEdit} className="flex flex-col gap-4">
            <DialogHeader>
              <DialogTitle>Editar variante en UvoPOS</DialogTitle>
              <DialogDescription>
                El SKU y el precio de esta variante los lleva UvoPOS: el cambio se ve aquí cuando el POS lo confirma.
              </DialogDescription>
            </DialogHeader>
            <div className="flex flex-col gap-2">
              <Label htmlFor="pos-variant-sku">SKU</Label>
              <Input id="pos-variant-sku" value={editSku} onChange={(e) => setEditSku(e.target.value)} />
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="pos-variant-price">Precio</Label>
              <Input
                id="pos-variant-price"
                type="number"
                min="0"
                step="1"
                value={editPrice}
                onChange={(e) => setEditPrice(e.target.value)}
              />
            </div>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setEditing(null)}>
                Cancelar
              </Button>
              <Button type="submit" disabled={editing !== null && busy === editing.id}>
                Enviar a UvoPOS
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
      {adjusting && (
        <PosStockAdjustDialog
          productId={productId}
          variationId={adjusting.id}
          title={`Ajustar stock: ${Object.values(adjusting.attributes ?? {}).join(' / ') || adjusting.sku}`}
          stock={adjusting.stock}
          open
          onOpenChange={(open) => !open && setAdjusting(null)}
          onDone={(ownership) => onCommand?.(ownership)}
        />
      )}
    </Card>
  )
}
