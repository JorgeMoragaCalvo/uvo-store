import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { toast } from 'sonner'
import { ArrowDown, ArrowUp, Pencil, Plus, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Badge } from '@/components/ui/badge'
import { Card, CardContent, CardHeader } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from '@/components/ui/alert-dialog'
import LoadFailed from '@/admin/components/LoadFailed'
import adminApi from '@/admin/services/adminApi'
import { hasPermission, useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import type { Attribute, AttributeType, AttributeValue } from '@/admin/types/admin'

const TYPE_LABELS: Record<AttributeType, { name: string; hint: string }> = {
  button: { name: 'Botones', hint: 'Tallas, tamaños, capacidades: pocos valores cortos.' },
  swatch: { name: 'Color', hint: 'Círculos de color en la ficha. Cada valor lleva su color.' },
  select: { name: 'Lista', hint: 'Una lista desplegable, para muchos valores (por ejemplo, medidas).' },
}

function errorMessage(err: unknown): string | undefined {
  return (err as { message?: string } | null)?.message
}

/** Un valor en orden: primero el sortOrder, después el nombre (como el backend). */
function ordered(values: AttributeValue[]): AttributeValue[] {
  return [...values].sort((a, b) => a.sortOrder - b.sortOrder || a.value.localeCompare(b.value, 'es'))
}

type AttributeDialog = { mode: 'create' } | { mode: 'edit'; attribute: Attribute }
type ValueDialog = { attribute: Attribute; value: AttributeValue }

/**
 * Etapa 1 por rubro. Los atributos de la tienda (Talla, Color, Material…) y sus valores. Con ellos se arman las
 * variantes de los productos. El tipo decide cómo se ven en la ficha: botones, círculos de color o una lista.
 */
export default function AttributesPage() {
  const headingRef = useRef<HTMLHeadingElement>(null)
  const user = useAdminAuthStore((state) => state.user)
  const canManage = hasPermission(user, 'products.manage')
  const [attributes, setAttributes] = useState<Attribute[] | null>(null)
  const [failed, setFailed] = useState(false)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)
  const [attributeDialog, setAttributeDialog] = useState<AttributeDialog | null>(null)
  const [attributeForm, setAttributeForm] = useState<{ name: string; type: AttributeType }>({ name: '', type: 'button' })
  const [valueDialog, setValueDialog] = useState<ValueDialog | null>(null)
  const [valueForm, setValueForm] = useState({ value: '', color: '#000000' })
  const [newValues, setNewValues] = useState<Record<number, { value: string; color: string }>>({})
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    adminApi.attributes
      .list()
      .then(setAttributes)
      .catch(() => {
        toast.error('No se pudieron cargar los atributos')
        setFailed(true)
      })
  }, [attempt])

  function retry() {
    setFailed(false)
    setAttempt((count) => count + 1)
  }

  function replace(updated: Attribute) {
    setAttributes((prev) => (prev ?? []).map((a) => (a.id === updated.id ? updated : a)))
  }

  function openAttributeDialog(dialog: AttributeDialog) {
    setAttributeForm(dialog.mode === 'edit' ? { name: dialog.attribute.name, type: dialog.attribute.type } : { name: '', type: 'button' })
    setAttributeDialog(dialog)
  }

  async function saveAttribute(event: FormEvent) {
    event.preventDefault()
    if (!attributeDialog) return
    if (!attributeForm.name.trim()) {
      toast.error('Escribe el nombre del atributo')
      return
    }
    setBusy(true)
    try {
      const request = { name: attributeForm.name.trim(), type: attributeForm.type }
      if (attributeDialog.mode === 'edit') {
        replace(await adminApi.attributes.update(attributeDialog.attribute.id, request))
        toast.success('Atributo actualizado')
      } else {
        const created = await adminApi.attributes.create(request)
        // Sin la lista cargada no se agrega: se vería como el único.
        setAttributes((prev) => prev && [...prev, created].sort((a, b) => a.name.localeCompare(b.name, 'es')))
        toast.success(`Atributo «${created.name}» creado: ahora agrégale valores`)
      }
      setAttributeDialog(null)
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo guardar el atributo')
    } finally {
      setBusy(false)
    }
  }

  async function deleteAttribute(attribute: Attribute) {
    try {
      await adminApi.attributes.delete(attribute.id)
      setAttributes((prev) => (prev ?? []).filter((a) => a.id !== attribute.id))
      toast.success('Atributo eliminado')
      headingRef.current?.focus()
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo eliminar el atributo')
    }
  }

  async function addValue(event: FormEvent, attribute: Attribute) {
    event.preventDefault()
    const draft = newValues[attribute.id] ?? { value: '', color: '#000000' }
    if (!draft.value.trim()) {
      toast.error(`Escribe el nuevo valor de ${attribute.name}`)
      return
    }
    try {
      replace(
        await adminApi.attributes.createValue(attribute.id, {
          value: draft.value.trim(),
          colorHex: attribute.type === 'swatch' ? draft.color : null,
        }),
      )
      setNewValues((prev) => ({ ...prev, [attribute.id]: { value: '', color: draft.color } }))
      toast.success(`Valor «${draft.value.trim()}» agregado`)
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo agregar el valor')
    }
  }

  function openValueDialog(attribute: Attribute, value: AttributeValue) {
    setValueForm({ value: value.value, color: value.colorHex ?? '#000000' })
    setValueDialog({ attribute, value })
  }

  async function saveValue(event: FormEvent) {
    event.preventDefault()
    if (!valueDialog) return
    if (!valueForm.value.trim()) {
      toast.error('Escribe el valor')
      return
    }
    setBusy(true)
    try {
      const { attribute, value } = valueDialog
      replace(
        await adminApi.attributes.updateValue(value.id, {
          value: valueForm.value.trim(),
          colorHex: attribute.type === 'swatch' || value.colorHex ? valueForm.color : null,
        }),
      )
      toast.success('Valor actualizado')
      setValueDialog(null)
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo guardar el valor')
    } finally {
      setBusy(false)
    }
  }

  async function deleteValue(value: AttributeValue) {
    try {
      replace(await adminApi.attributes.deleteValue(value.id))
      toast.success(`Valor «${value.value}» eliminado`)
      headingRef.current?.focus()
    } catch (err) {
      // Un valor en uso: el servidor dice cuántas variantes lo usan y qué hacer.
      toast.error(errorMessage(err) ?? 'No se pudo eliminar el valor')
    }
  }

  // Subir o bajar reescribe el orden de todos los valores (1, 2, 3…): así no quedan empates de filas antiguas.
  async function move(attribute: Attribute, index: number, direction: -1 | 1) {
    const list = ordered(attribute.values)
    const target = index + direction
    if (target < 0 || target >= list.length) return
    ;[list[index], list[target]] = [list[target], list[index]]
    setBusy(true)
    try {
      let latest: Attribute | null = null
      for (const [position, value] of list.entries()) {
        if (value.sortOrder === position + 1) continue
        latest = await adminApi.attributes.updateValue(value.id, {
          value: value.value,
          colorHex: value.colorHex,
          sortOrder: position + 1,
        })
      }
      if (latest) replace(latest)
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo cambiar el orden')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-col gap-1">
          <h1 ref={headingRef} tabIndex={-1} className="text-2xl font-semibold outline-none">
            Atributos
          </h1>
          <p className="text-sm text-muted-foreground">
            Las opciones con que se arman las variantes de un producto: talla, color, material… Créalos aquí y elígelos
            al editar un producto con variantes.
          </p>
        </div>
        {canManage && (
          <Button onClick={() => openAttributeDialog({ mode: 'create' })}>
            <Plus className="size-4" />
            Nuevo atributo
          </Button>
        )}
      </div>

      {failed && <LoadFailed message="No se pudieron cargar los atributos." onRetry={retry} />}
      {attributes === null && !failed && <p className="text-muted-foreground">Cargando…</p>}
      {attributes !== null && attributes.length === 0 && (
        <p className="text-muted-foreground">Todavía no hay atributos. Crea el primero, por ejemplo «Talla».</p>
      )}

      {(attributes ?? []).map((attribute) => {
        const values = ordered(attribute.values)
        const draft = newValues[attribute.id] ?? { value: '', color: '#000000' }
        return (
          <Card key={attribute.id}>
            <CardHeader className="flex flex-row flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <h2 className="text-lg font-semibold">{attribute.name}</h2>
                <Badge variant="secondary">{TYPE_LABELS[attribute.type]?.name ?? attribute.type}</Badge>
              </div>
              {canManage && (
                <div className="flex gap-1">
                  <Button
                    variant="ghost"
                    size="icon"
                    aria-label={`Editar el atributo ${attribute.name}`}
                    onClick={() => openAttributeDialog({ mode: 'edit', attribute })}
                  >
                    <Pencil className="size-4" />
                  </Button>
                  <AlertDialog>
                    <AlertDialogTrigger asChild>
                      <Button variant="ghost" size="icon" aria-label={`Eliminar el atributo ${attribute.name}`}>
                        <Trash2 className="size-4 text-destructive" />
                      </Button>
                    </AlertDialogTrigger>
                    <AlertDialogContent>
                      <AlertDialogHeader>
                        <AlertDialogTitle>¿Eliminar el atributo «{attribute.name}»?</AlertDialogTitle>
                        <AlertDialogDescription>
                          Solo se puede eliminar sin valores: primero elimina sus valores.
                        </AlertDialogDescription>
                      </AlertDialogHeader>
                      <AlertDialogFooter>
                        <AlertDialogCancel>Cancelar</AlertDialogCancel>
                        <AlertDialogAction onClick={() => deleteAttribute(attribute)}>Eliminar</AlertDialogAction>
                      </AlertDialogFooter>
                    </AlertDialogContent>
                  </AlertDialog>
                </div>
              )}
            </CardHeader>
            <CardContent className="flex flex-col gap-4">
              {values.length === 0 ? (
                <p className="text-sm text-muted-foreground">Sin valores todavía.</p>
              ) : (
                <div className="overflow-x-auto rounded-md border">
                  <Table>
                    <TableHeader>
                      <TableRow>
                        <TableHead>Valor</TableHead>
                        {canManage && <TableHead className="text-right">Acciones</TableHead>}
                      </TableRow>
                    </TableHeader>
                    <TableBody>
                      {values.map((value, index) => (
                        <TableRow key={value.id}>
                          <TableCell>
                            <div className="flex items-center gap-2">
                              {value.colorHex && (
                                <span
                                  aria-hidden="true"
                                  className="inline-block size-5 rounded-full border"
                                  style={{ backgroundColor: value.colorHex }}
                                />
                              )}
                              <span>{value.value}</span>
                              {value.colorHex && <span className="text-xs text-muted-foreground">{value.colorHex}</span>}
                            </div>
                          </TableCell>
                          {canManage && (
                            <TableCell>
                              <div className="flex justify-end gap-1">
                                <Button
                                  variant="ghost"
                                  size="icon"
                                  disabled={busy || index === 0}
                                  aria-label={`Subir ${value.value}`}
                                  onClick={() => move(attribute, index, -1)}
                                >
                                  <ArrowUp className="size-4" />
                                </Button>
                                <Button
                                  variant="ghost"
                                  size="icon"
                                  disabled={busy || index === values.length - 1}
                                  aria-label={`Bajar ${value.value}`}
                                  onClick={() => move(attribute, index, 1)}
                                >
                                  <ArrowDown className="size-4" />
                                </Button>
                                <Button
                                  variant="ghost"
                                  size="icon"
                                  aria-label={`Editar ${value.value}`}
                                  onClick={() => openValueDialog(attribute, value)}
                                >
                                  <Pencil className="size-4" />
                                </Button>
                                <AlertDialog>
                                  <AlertDialogTrigger asChild>
                                    <Button variant="ghost" size="icon" aria-label={`Eliminar ${value.value}`}>
                                      <Trash2 className="size-4 text-destructive" />
                                    </Button>
                                  </AlertDialogTrigger>
                                  <AlertDialogContent>
                                    <AlertDialogHeader>
                                      <AlertDialogTitle>¿Eliminar el valor «{value.value}»?</AlertDialogTitle>
                                      <AlertDialogDescription>
                                        Si alguna variante lo usa, no se puede eliminar: desactiva esas variantes si ya
                                        no lo vendes.
                                      </AlertDialogDescription>
                                    </AlertDialogHeader>
                                    <AlertDialogFooter>
                                      <AlertDialogCancel>Cancelar</AlertDialogCancel>
                                      <AlertDialogAction onClick={() => deleteValue(value)}>Eliminar</AlertDialogAction>
                                    </AlertDialogFooter>
                                  </AlertDialogContent>
                                </AlertDialog>
                              </div>
                            </TableCell>
                          )}
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                </div>
              )}
              {canManage && (
                <form className="flex flex-wrap items-end gap-2" onSubmit={(event) => addValue(event, attribute)}>
                  <div className="flex flex-col gap-1">
                    <Label htmlFor={`attribute-${attribute.id}-new`}>Nuevo valor de {attribute.name}</Label>
                    <Input
                      id={`attribute-${attribute.id}-new`}
                      className="w-56"
                      value={draft.value}
                      onChange={(event) =>
                        setNewValues((prev) => ({ ...prev, [attribute.id]: { ...draft, value: event.target.value } }))
                      }
                    />
                  </div>
                  {attribute.type === 'swatch' && (
                    <div className="flex flex-col gap-1">
                      <Label htmlFor={`attribute-${attribute.id}-color`}>Color</Label>
                      <Input
                        id={`attribute-${attribute.id}-color`}
                        type="color"
                        className="w-14 p-1"
                        value={draft.color}
                        onChange={(event) =>
                          setNewValues((prev) => ({ ...prev, [attribute.id]: { ...draft, color: event.target.value } }))
                        }
                      />
                    </div>
                  )}
                  <Button type="submit" variant="outline">
                    Agregar valor
                  </Button>
                </form>
              )}
            </CardContent>
          </Card>
        )
      })}

      <Dialog open={attributeDialog !== null} onOpenChange={(open) => !open && setAttributeDialog(null)}>
        <DialogContent>
          <form className="flex flex-col gap-4" onSubmit={saveAttribute}>
            <DialogHeader>
              <DialogTitle>{attributeDialog?.mode === 'edit' ? 'Editar atributo' : 'Nuevo atributo'}</DialogTitle>
              <DialogDescription>Por ejemplo «Talla», «Color» o «Material».</DialogDescription>
            </DialogHeader>
            <div className="flex flex-col gap-2">
              <Label htmlFor="attribute-name">Nombre</Label>
              <Input
                id="attribute-name"
                required
                value={attributeForm.name}
                onChange={(event) => setAttributeForm({ ...attributeForm, name: event.target.value })}
              />
            </div>
            <fieldset className="flex flex-col gap-2">
              <legend className="mb-1 text-sm font-medium">Cómo se elige en la tienda</legend>
              {(Object.keys(TYPE_LABELS) as AttributeType[]).map((type) => (
                <label key={type} className="flex items-start gap-2 text-sm">
                  <input
                    type="radio"
                    name="attribute-type"
                    className="mt-1 size-4"
                    checked={attributeForm.type === type}
                    onChange={() => setAttributeForm({ ...attributeForm, type })}
                  />
                  <span>
                    <span className="font-medium">{TYPE_LABELS[type].name}</span>
                    <span className="block text-muted-foreground">{TYPE_LABELS[type].hint}</span>
                  </span>
                </label>
              ))}
            </fieldset>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setAttributeDialog(null)}>
                Cancelar
              </Button>
              <Button type="submit" disabled={busy}>
                {busy ? 'Guardando…' : 'Guardar'}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      <Dialog open={valueDialog !== null} onOpenChange={(open) => !open && setValueDialog(null)}>
        <DialogContent>
          <form className="flex flex-col gap-4" onSubmit={saveValue}>
            <DialogHeader>
              <DialogTitle>Editar valor</DialogTitle>
              <DialogDescription>
                {valueDialog ? `Atributo «${valueDialog.attribute.name}». Las variantes que lo usan cambian solas.` : ''}
              </DialogDescription>
            </DialogHeader>
            <div className="flex flex-col gap-2">
              <Label htmlFor="value-name">Valor</Label>
              <Input
                id="value-name"
                required
                value={valueForm.value}
                onChange={(event) => setValueForm({ ...valueForm, value: event.target.value })}
              />
            </div>
            {(valueDialog?.attribute.type === 'swatch' || valueDialog?.value.colorHex) && (
              <div className="flex flex-col gap-2">
                <Label htmlFor="value-color">Color</Label>
                <Input
                  id="value-color"
                  type="color"
                  className="w-14 p-1"
                  value={valueForm.color}
                  onChange={(event) => setValueForm({ ...valueForm, color: event.target.value })}
                />
              </div>
            )}
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setValueDialog(null)}>
                Cancelar
              </Button>
              <Button type="submit" disabled={busy}>
                {busy ? 'Guardando…' : 'Guardar'}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </div>
  )
}
