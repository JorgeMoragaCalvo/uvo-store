import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { toast } from 'sonner'
import { Pencil, Plus, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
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
import type { BrandDto } from '@/admin/types/admin'

function errorMessage(err: unknown): string | undefined {
  return (err as { message?: string } | null)?.message
}

function byName(brands: BrandDto[]): BrandDto[] {
  return [...brands].sort((a, b) => a.name.localeCompare(b.name, 'es'))
}

type BrandDialog = { mode: 'create' } | { mode: 'edit'; brand: BrandDto }

/**
 * Etapa 2 por rubro. Las marcas de la tienda. Se eligen al editar un producto, donde también se pueden crear; aquí se
 * renombran y se eliminan las que ya no se usan.
 */
export default function BrandsPage() {
  const headingRef = useRef<HTMLHeadingElement>(null)
  const user = useAdminAuthStore((state) => state.user)
  const canManage = hasPermission(user, 'products.manage')
  const [brands, setBrands] = useState<BrandDto[] | null>(null)
  const [failed, setFailed] = useState(false)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)
  const [dialog, setDialog] = useState<BrandDialog | null>(null)
  const [name, setName] = useState('')
  const [saving, setSaving] = useState(false)

  useEffect(() => {
    adminApi.brands
      .list()
      .then((list) => setBrands(byName(list)))
      .catch(() => {
        toast.error('No se pudieron cargar las marcas')
        setFailed(true)
      })
  }, [attempt])

  function retry() {
    setFailed(false)
    setAttempt((count) => count + 1)
  }

  function openDialog(next: BrandDialog) {
    setName(next.mode === 'edit' ? next.brand.name : '')
    setDialog(next)
  }

  async function save(event: FormEvent) {
    event.preventDefault()
    if (!dialog) return
    if (!name.trim()) {
      toast.error('Escribe el nombre de la marca')
      return
    }
    setSaving(true)
    try {
      if (dialog.mode === 'edit') {
        const updated = await adminApi.brands.update(dialog.brand.id, { name: name.trim() })
        setBrands((prev) => byName((prev ?? []).map((brand) => (brand.id === updated.id ? updated : brand))))
        toast.success('Marca actualizada')
      } else {
        const created = await adminApi.brands.create({ name: name.trim() })
        // Sin la lista cargada no se agrega: se vería como la única.
        setBrands((prev) => prev && byName([...prev, created]))
        toast.success(`Marca «${created.name}» creada`)
      }
      setDialog(null)
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo guardar la marca')
    } finally {
      setSaving(false)
    }
  }

  async function remove(brand: BrandDto) {
    try {
      await adminApi.brands.delete(brand.id)
      setBrands((prev) => (prev ?? []).filter((b) => b.id !== brand.id))
      toast.success('Marca eliminada')
      // La fila (y el botón que abrió el diálogo) ya no existe: el foco va al título.
      headingRef.current?.focus()
    } catch (err) {
      // Una marca en uso: el servidor dice cuántos productos la usan.
      toast.error(errorMessage(err) ?? 'No se pudo eliminar la marca')
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-col gap-1">
          <h1 ref={headingRef} tabIndex={-1} className="text-2xl font-semibold outline-none">
            Marcas
          </h1>
          <p className="max-w-3xl text-sm text-muted-foreground">
            La marca de cada producto se elige al crearlo o editarlo. En la tienda se ve sobre su nombre, y al pulsarla
            aparecen todos los productos de esa marca.
          </p>
        </div>
        {canManage && (
          <Button onClick={() => openDialog({ mode: 'create' })}>
            <Plus className="size-4" />
            Nueva marca
          </Button>
        )}
      </div>

      {failed && <LoadFailed message="No se pudieron cargar las marcas." onRetry={retry} />}
      {brands === null && !failed && <p className="text-muted-foreground">Cargando…</p>}
      {brands !== null && brands.length === 0 && (
        <p className="text-muted-foreground">Todavía no hay marcas. Crea la primera aquí o desde un producto.</p>
      )}

      {brands !== null && brands.length > 0 && (
        <div className="rounded-lg border bg-background">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Marca</TableHead>
                <TableHead>Productos</TableHead>
                {canManage && <TableHead className="text-right">Acciones</TableHead>}
              </TableRow>
            </TableHeader>
            <TableBody>
              {brands.map((brand) => (
                <TableRow key={brand.id}>
                  <TableCell className="font-medium">{brand.name}</TableCell>
                  <TableCell className="text-muted-foreground">{brand.productsCount}</TableCell>
                  {canManage && (
                    <TableCell>
                      <div className="flex justify-end gap-1">
                        <Button
                          variant="ghost"
                          size="icon"
                          aria-label={`Editar ${brand.name}`}
                          onClick={() => openDialog({ mode: 'edit', brand })}
                        >
                          <Pencil className="size-4" />
                        </Button>
                        <AlertDialog>
                          <AlertDialogTrigger asChild>
                            <Button variant="ghost" size="icon" aria-label={`Eliminar ${brand.name}`}>
                              <Trash2 className="size-4 text-destructive" />
                            </Button>
                          </AlertDialogTrigger>
                          <AlertDialogContent>
                            <AlertDialogHeader>
                              <AlertDialogTitle>¿Eliminar la marca «{brand.name}»?</AlertDialogTitle>
                              <AlertDialogDescription>
                                Si algún producto la usa, también uno descontinuado, no se puede eliminar: primero quítala
                                de ese producto.
                              </AlertDialogDescription>
                            </AlertDialogHeader>
                            <AlertDialogFooter>
                              <AlertDialogCancel>Cancelar</AlertDialogCancel>
                              <AlertDialogAction onClick={() => remove(brand)}>Eliminar</AlertDialogAction>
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

      <Dialog open={dialog !== null} onOpenChange={(open) => !open && setDialog(null)}>
        <DialogContent>
          <form className="flex flex-col gap-4" onSubmit={save}>
            <DialogHeader>
              <DialogTitle>{dialog?.mode === 'edit' ? 'Editar marca' : 'Nueva marca'}</DialogTitle>
              <DialogDescription>
                {dialog?.mode === 'edit' ? 'El cambio se ve en todos sus productos.' : 'Por ejemplo «Nike» o «Bosch».'}
              </DialogDescription>
            </DialogHeader>
            <div className="flex flex-col gap-2">
              <Label htmlFor="brand-name">Nombre</Label>
              <Input id="brand-name" required maxLength={80} value={name} onChange={(event) => setName(event.target.value)} />
            </div>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setDialog(null)}>
                Cancelar
              </Button>
              <Button type="submit" disabled={saving}>
                {saving ? 'Guardando…' : 'Guardar'}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </div>
  )
}
