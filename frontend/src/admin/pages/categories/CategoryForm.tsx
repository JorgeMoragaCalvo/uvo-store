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
import { LoadFailedPage } from '@/admin/components/LoadFailed'
import NewImagesPreview from '@/admin/components/NewImagesPreview'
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

/**
 * Etapa 5 por rubro. La guía que usa una categoría sin guía propia: la de su categoría padre más cercana que tenga, igual
 * que la resuelve el servidor (SizeGuides). `visited` corta un ciclo que ya exista en los datos.
 */
function inheritedGuideOwner(categories: CategoryDto[], parentId: string): CategoryDto | null {
  const visited = new Set<number>()
  let current = categories.find((category) => String(category.id) === parentId)
  while (current && !visited.has(current.id)) {
    if (current.sizeGuideImage) return current
    visited.add(current.id)
    const next: number | null = current.parentId
    current = categories.find((category) => category.id === next)
  }
  return null
}

const MAX_SIZE_GUIDE_TEXT = 1000

interface FormState {
  name: string
  description: string
  parentId: string
  active: boolean
  sortOrder: string
  isFeatured: boolean
  sizeGuideText: string
}

const EMPTY_FORM: FormState = {
  name: '',
  description: '',
  parentId: '',
  active: true,
  sortOrder: '0',
  isFeatured: false,
  sizeGuideText: '',
}

export default function CategoryForm() {
  const { id } = useParams()
  const isEdit = Boolean(id)
  const navigate = useNavigate()

  const [categories, setCategories] = useState<CategoryDto[]>([])
  const [form, setForm] = useState<FormState>(EMPTY_FORM)
  const [image, setImage] = useState<File | null>(null)
  const [currentImage, setCurrentImage] = useState<string | null>(null)
  const [sizeGuide, setSizeGuide] = useState<File | null>(null)
  const [currentSizeGuide, setCurrentSizeGuide] = useState<string | null>(null)
  // «Quitar» en la vista previa sube la clave de su campo: React lo rehace vacío, porque un campo de archivo no se vacía
  // desde el estado. Una por campo, para que quitar una no borre la otra.
  const [imageInputKey, setImageInputKey] = useState(0)
  const [sizeGuideInputKey, setSizeGuideInputKey] = useState(0)
  const [loading, setLoading] = useState(isEdit)
  const [loadFailed, setLoadFailed] = useState(false)
  // Sube con «Reintentar»: vuelve a pedir lo que no cargó.
  const [attempt, setAttempt] = useState(0)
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
          sizeGuideText: category.sizeGuideText ?? '',
        })
        setCurrentImage(category.image)
        setCurrentSizeGuide(category.sizeGuideImage)
      })
      .catch(() => {
        setLoadFailed(true)
        toast.error('No se pudo cargar la categoría')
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
      const data = new FormData()
      data.append('name', form.name)
      data.append('description', form.description)
      if (form.parentId) data.append('parentId', form.parentId)
      data.append('active', String(form.active))
      data.append('sortOrder', form.sortOrder || '0')
      data.append('isFeatured', String(form.isFeatured))
      if (image) data.append('image', image)
      if (sizeGuide) data.append('sizeGuideImage', sizeGuide)
      // Sin imagen no hay texto que guardar: el servidor lo rechazaría. Pasa si se elige un archivo, se escribe y
      // después se quita el archivo.
      data.append('sizeGuideText', sizeGuide || currentSizeGuide ? form.sizeGuideText : '')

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

  async function handleRemoveSizeGuide() {
    if (!id) return
    try {
      await adminApi.categories.removeSizeGuide(Number(id))
      setCurrentSizeGuide(null)
      setForm((current) => ({ ...current, sizeGuideText: '' }))
      toast.success('Guía de tallas eliminada')
    } catch {
      toast.error('No se pudo eliminar la guía de tallas')
    }
  }

  if (loading) {
    return <p className="text-muted-foreground">Cargando…</p>
  }

  if (loadFailed) {
    return (
      <LoadFailedPage
        title="Editar categoría"
        message="No se pudo cargar la categoría."
        backLabel="Volver a las categorías"
        onBack={() => navigate('/admin/categories')}
        onRetry={retryLoad}
      />
    )
  }

  // Al editar no se ofrece la propia categoría ni sus subcategorías: cualquiera de ellas como padre sería un ciclo.
  const excluded = id ? descendantIds(categories, Number(id)) : new Set<number>()
  const otherCategories = categories.filter((c) => String(c.id) !== id && !excluded.has(c.id))
  const guideOwner = inheritedGuideOwner(categories, form.parentId)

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
                    Al entrar a la categoría padre se ven también los productos de sus subcategorías activas. Ten en
                    cuenta: por ahora la tienda muestra solo las categorías principales en el menú, el pie de página, la
                    portada y el filtro de la Tienda. A una subcategoría se llega con su enlace directo.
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
                key={`image-${imageInputKey}`}
                id="image"
                type="file"
                accept="image/*"
                aria-describedby="image-hint"
                onChange={(event) => setImage(event.target.files?.[0] ?? null)}
              />
              <ImageHint id="image-hint" kind="category" />
              <NewImagesPreview
                files={image ? [image] : []}
                shape="circle"
                label="Nueva imagen de la categoría"
                note={currentImage ? 'Reemplaza a la imagen actual al guardar.' : 'Imagen nueva, sin guardar.'}
                onRemove={() => {
                  setImage(null)
                  setImageInputKey((key) => key + 1)
                }}
              />
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-1">
              Guía de tallas
              <FieldHelp label="Guía de tallas">
                <p>Una imagen con las medidas de cada talla. En la tienda, el cliente la abre desde la ficha del producto.</p>
                <p>
                  Vale para los productos de esta categoría y para los de sus subcategorías, salvo las que tengan su propia
                  guía.
                </p>
                <p>Ejemplo: una guía en «Mujer» sirve para «Poleras» y «Vestidos».</p>
                <p>Si no vendes por talla, déjala vacía: no se muestra nada.</p>
              </FieldHelp>
            </CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            {!currentSizeGuide && !sizeGuide && guideOwner && (
              <p className="text-sm text-muted-foreground">
                Usa la guía de «{guideOwner.name}». Si subes una aquí, la reemplaza en esta categoría.
              </p>
            )}
            {currentSizeGuide && (
              <div className="flex items-center gap-3">
                <img
                  src={currentSizeGuide}
                  alt="Guía de tallas actual"
                  loading="lazy"
                  className="size-20 rounded border object-contain"
                />
                <Button type="button" variant="outline" size="sm" onClick={handleRemoveSizeGuide}>
                  Quitar guía
                </Button>
              </div>
            )}
            <div className="flex flex-col gap-2">
              <div className="flex items-center gap-1">
                <Label htmlFor="size-guide">{currentSizeGuide ? 'Reemplazar imagen de la guía' : 'Imagen de la guía'}</Label>
                <ImageHelp label="Imagen de la guía" kind="sizeGuide" />
              </div>
              <Input
                key={`size-guide-${sizeGuideInputKey}`}
                id="size-guide"
                type="file"
                accept="image/*"
                aria-describedby="size-guide-hint"
                onChange={(event) => setSizeGuide(event.target.files?.[0] ?? null)}
              />
              <ImageHint id="size-guide-hint" kind="sizeGuide" />
              <NewImagesPreview
                files={sizeGuide ? [sizeGuide] : []}
                shape="whole"
                label="Nueva guía de tallas"
                note={currentSizeGuide ? 'Reemplaza a la guía actual al guardar.' : 'Guía nueva, sin guardar.'}
                onRemove={() => {
                  setSizeGuide(null)
                  setSizeGuideInputKey((key) => key + 1)
                }}
              />
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="size-guide-text">Indicaciones (opcional)</Label>
              <Textarea
                id="size-guide-text"
                rows={3}
                maxLength={MAX_SIZE_GUIDE_TEXT}
                placeholder="Si estás entre dos tallas, elige la mayor."
                value={form.sizeGuideText}
                disabled={!currentSizeGuide && !sizeGuide}
                aria-describedby="size-guide-text-hint"
                onChange={(event) => setForm({ ...form, sizeGuideText: event.target.value })}
              />
              <p id="size-guide-text-hint" className="text-xs text-muted-foreground">
                {currentSizeGuide || sizeGuide
                  ? 'Se muestran debajo de la imagen. Escribe aquí también las medidas: quien usa un lector de pantalla no puede leer la imagen.'
                  : 'Primero elige la imagen de la guía.'}
              </p>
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
