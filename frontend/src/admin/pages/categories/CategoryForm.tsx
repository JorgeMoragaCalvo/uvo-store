import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'
import { Switch } from '@/components/ui/switch'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import adminApi from '@/admin/services/adminApi'
import FieldHelp from '@/admin/components/FieldHelp'
import { ImageHelp, ImageHint } from '@/admin/components/ImageGuidance'
import type { CategoryDto, PosCategoryLink } from '@/admin/types/admin'

/** Radix no admite un SelectItem con valor vacío: este valor representa «Sin categoría padre». */
const NO_PARENT = 'none'

/** Las subcategorías de `id` a cualquier profundidad. Elegir una de ellas como padre formaría un ciclo. */
function descendantIds(categories: CategoryDto[], id: number): Set<number> {
  const childrenOf = new Map<number, number[]>()
  for (const category of categories) {
    if (category.parentId == null) continue
    childrenOf.set(category.parentId, [...(childrenOf.get(category.parentId) ?? []), category.id])
  }
  const found = new Set<number>()
  const pending = [...(childrenOf.get(id) ?? [])]
  for (let i = 0; i < pending.length; i++) {
    const current = pending[i]
    // `found` corta un ciclo que ya exista en los datos; si no, el recorrido no terminaría.
    if (found.has(current) || current === id) continue
    found.add(current)
    pending.push(...(childrenOf.get(current) ?? []))
  }
  return found
}

interface FormState {
  name: string
  description: string
  parentId: string
  active: boolean
  sortOrder: string
  isFeatured: boolean
}

const EMPTY_FORM: FormState = {
  name: '',
  description: '',
  parentId: '',
  active: true,
  sortOrder: '0',
  isFeatured: false,
}

export default function CategoryForm() {
  const { id } = useParams()
  const isEdit = Boolean(id)
  const navigate = useNavigate()

  const [categories, setCategories] = useState<CategoryDto[]>([])
  const [form, setForm] = useState<FormState>(EMPTY_FORM)
  const [image, setImage] = useState<File | null>(null)
  const [currentImage, setCurrentImage] = useState<string | null>(null)
  const [loading, setLoading] = useState(isEdit)
  const [saving, setSaving] = useState(false)
  // F4 (S4). El vínculo con UvoPOS al editar; al crear, si se puede crear también allí.
  const [posLink, setPosLink] = useState<PosCategoryLink | null>(null)
  const [publishing, setPublishing] = useState(false)
  const [canCreateInPos, setCanCreateInPos] = useState(false)
  const [createInPos, setCreateInPos] = useState(true)

  useEffect(() => {
    if (id) {
      adminApi.categories
        .posLink(Number(id))
        .then(setPosLink)
        .catch(() => setPosLink(null))
    } else {
      adminApi.products
        .posCapabilities()
        .then((capabilities) => setCanCreateInPos(capabilities.createCategories))
        .catch(() => setCanCreateInPos(false))
    }
  }, [id])

  async function handlePublish() {
    if (!id) return
    setPublishing(true)
    try {
      setPosLink(await adminApi.categories.publishToPos(Number(id)))
      toast.success('Enviada a UvoPOS')
    } catch (err) {
      toast.error((err as { message?: string })?.message ?? 'No se pudo crear en UvoPOS')
    } finally {
      setPublishing(false)
    }
  }

  useEffect(() => {
    adminApi.categories.list().then(setCategories).catch(() => toast.error('No se pudieron cargar las categorías'))
  }, [])

  useEffect(() => {
    if (!id) return
    adminApi.categories
      .getById(Number(id))
      .then((category) => {
        setForm({
          name: category.name,
          description: category.description ?? '',
          parentId: category.parentId ? String(category.parentId) : '',
          active: category.active,
          sortOrder: String(category.sortOrder),
          isFeatured: false,
        })
        setCurrentImage(category.image)
      })
      .catch(() => toast.error('No se pudo cargar la categoría'))
      .finally(() => setLoading(false))
  }, [id])

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    setSaving(true)
    try {
      const data = new FormData()
      data.append('name', form.name)
      data.append('description', form.description)
      if (form.parentId) data.append('parentId', form.parentId)
      data.append('active', String(form.active))
      data.append('sortOrder', form.sortOrder || '0')
      data.append('isFeatured', String(form.isFeatured))
      if (image) data.append('image', image)

      if (isEdit) {
        await adminApi.categories.update(Number(id), data)
        toast.success('Categoría actualizada')
      } else {
        const created = await adminApi.categories.create(data)
        toast.success('Categoría creada')
        if (canCreateInPos && createInPos) {
          try {
            await adminApi.categories.publishToPos(created.id)
            toast.success('Enviada a UvoPOS')
          } catch (err) {
            const reason = (err as { message?: string })?.message
            toast.error(`La categoría se creó en la tienda, pero no en UvoPOS${reason ? `: ${reason}` : ''}`)
          }
        }
      }
      navigate('/admin/categories')
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo guardar la categoría')
    } finally {
      setSaving(false)
    }
  }

  async function handleRemoveImage() {
    if (!id) return
    try {
      await adminApi.categories.removeImage(Number(id))
      setCurrentImage(null)
      toast.success('Imagen eliminada')
    } catch {
      toast.error('No se pudo eliminar la imagen')
    }
  }

  if (loading) {
    return <p className="text-muted-foreground">Cargando…</p>
  }

  // Al editar no se ofrece la propia categoría ni sus subcategorías: cualquiera de ellas como padre sería un ciclo.
  const excluded = id ? descendantIds(categories, Number(id)) : new Set<number>()
  const otherCategories = categories.filter((c) => String(c.id) !== id && !excluded.has(c.id))

  return (
    <div className="flex flex-col gap-4">
      <h1 className="text-2xl font-semibold">{isEdit ? 'Editar categoría' : 'Nueva categoría'}</h1>
      {posLink?.linked && <p className="text-sm text-muted-foreground">Vinculada a UvoPOS.</p>}
      {posLink?.linked && (
        <p className="text-sm text-muted-foreground">
          El nombre y la visibilidad se cambian en UvoPOS: al guardar se envían allá y se ven aquí cuando el POS los
          confirma.
        </p>
      )}
      {posLink?.status === 'PENDING' && (
        <p role="status" className="text-sm text-muted-foreground">
          {posLink.kind === 'CATEGORY_EDIT' ? 'Cambio enviado a UvoPOS, esperando su respuesta…' : 'Creándose en UvoPOS…'}
        </p>
      )}
      {posLink?.status === 'REJECTED' && posLink.error && (
        <p role="alert" className="text-sm text-red-700">
          {posLink.kind === 'CATEGORY_EDIT' ? 'UvoPOS no aplicó el último cambio' : 'UvoPOS rechazó crearla'}:{' '}
          {posLink.error}
        </p>
      )}
      {posLink?.canPublish && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border p-3 text-sm">
          <p className="text-muted-foreground">Esta categoría está solo en la tienda.</p>
          <Button type="button" variant="outline" size="sm" disabled={publishing} onClick={handlePublish}>
            Crear en UvoPOS
          </Button>
        </div>
      )}

      <form className="flex flex-col gap-4" onSubmit={handleSubmit}>
        <Card>
          <CardHeader>
            <CardTitle>Información general</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            <div className="flex flex-col gap-2">
              <Label htmlFor="name">Nombre</Label>
              <Input
                id="name"
                required
                value={form.name}
                onChange={(event) => setForm({ ...form, name: event.target.value })}
              />
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="description">Descripción</Label>
              <Textarea
                id="description"
                rows={3}
                value={form.description}
                onChange={(event) => setForm({ ...form, description: event.target.value })}
              />
            </div>
            <div className="flex flex-col gap-2">
              <div className="flex items-center gap-1">
                <Label htmlFor="parent-category">Categoría padre</Label>
                <FieldHelp label="Categoría padre">
                  <p>Sirve para poner esta categoría dentro de otra, como subcategoría.</p>
                  <p>Ejemplo: «Labiales» con padre «Maquillaje».</p>
                  <p>Si es una categoría principal, deja «Sin categoría padre».</p>
                  <p>
                    Ten en cuenta: por ahora la tienda muestra solo las categorías principales en el menú, el pie de
                    página, la portada y el filtro de la Tienda. Los productos de una subcategoría se encuentran en
                    «Todos los productos», con el buscador o con su enlace directo, pero no al entrar a la categoría
                    padre.
                  </p>
                  <p>Una categoría que tiene subcategorías no se puede eliminar.</p>
                </FieldHelp>
              </div>
              <Select
                value={form.parentId || NO_PARENT}
                onValueChange={(value) => setForm({ ...form, parentId: value === NO_PARENT ? '' : value })}
              >
                <SelectTrigger id="parent-category">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value={NO_PARENT}>Sin categoría padre</SelectItem>
                  {otherCategories.map((category) => (
                    <SelectItem key={category.id} value={String(category.id)}>
                      {category.name}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </div>
            <div className="flex flex-col gap-2">
              <div className="flex items-center gap-1">
                <Label htmlFor="sortOrder">Orden</Label>
                <FieldHelp label="Orden">
                  <p>Define en qué lugar aparece la categoría en la tienda: el número más bajo va primero.</p>
                  <p>
                    Ejemplo: Maquillaje = 1, Cuidado facial = 2, Perfumes = 3. Si dos tienen el mismo número, se
                    ordenan alfabéticamente.
                  </p>
                  <p>
                    Importa porque el menú superior muestra solo las 5 primeras, el pie de página las 6 primeras y la
                    portada la cantidad que fijes en «Config. de tienda → Secciones del home».
                  </p>
                  <p>Solo cuenta para las categorías principales.</p>
                </FieldHelp>
              </div>
              <Input
                id="sortOrder"
                type="number"
                value={form.sortOrder}
                onChange={(event) => setForm({ ...form, sortOrder: event.target.value })}
              />
            </div>
            <div className="flex items-center justify-between rounded-md border px-3 py-2">
              <Label htmlFor="active">Activa</Label>
              <Switch id="active" checked={form.active} onCheckedChange={(checked) => setForm({ ...form, active: checked })} />
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Imagen</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            {currentImage && (
              <div className="flex items-center gap-3">
                <img src={currentImage} alt="Imagen actual de la categoría" loading="lazy" className="size-20 rounded object-cover" />
                <Button type="button" variant="outline" size="sm" onClick={handleRemoveImage}>
                  Quitar imagen
                </Button>
              </div>
            )}
            <div className="flex flex-col gap-2">
              <div className="flex items-center gap-1">
                <Label htmlFor="image">{currentImage ? 'Reemplazar imagen' : 'Imagen'}</Label>
                <ImageHelp label="Imagen de la categoría" kind="category" />
              </div>
              <Input
                id="image"
                type="file"
                accept="image/*"
                aria-describedby="image-hint"
                onChange={(event) => setImage(event.target.files?.[0] ?? null)}
              />
              <ImageHint id="image-hint" kind="category" />
            </div>
          </CardContent>
        </Card>

        {!isEdit && canCreateInPos && (
          <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={createInPos} onChange={(event) => setCreateInPos(event.target.checked)} />
            Crear también en UvoPOS
          </label>
        )}

        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => navigate('/admin/categories')}>
            Cancelar
          </Button>
          <Button type="submit" disabled={saving}>
            {saving ? 'Guardando…' : 'Guardar'}
          </Button>
        </div>
      </form>
    </div>
  )
}
