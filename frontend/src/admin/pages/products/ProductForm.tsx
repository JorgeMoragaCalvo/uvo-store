import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'
import { Switch } from '@/components/ui/switch'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import adminApi from '@/admin/services/adminApi'
import api from '@/services/api'
import type {
  CategoryDto,
  PosOwnedField,
  PosOwnershipDto,
  PosPendingCommand,
  ProductImageDto,
  ProductVariationDto,
} from '@/admin/types/admin'
import type { BrandRef } from '@/types/api'
import SpecsEditor from '@/admin/pages/products/SpecsEditor'
import { filledSpecs, specsError, toRows } from '@/admin/pages/products/specs'
import type { SpecRow } from '@/admin/pages/products/specs'
import VariationsEditor from '@/admin/pages/products/VariationsEditor'
import PosCommandStatus from '@/admin/pages/products/PosCommandStatus'
import PosStockAdjustDialog from '@/admin/pages/products/PosStockAdjustDialog'
import { ImageHelp, ImageHint } from '@/admin/components/ImageGuidance'
import NewImagesPreview from '@/admin/components/NewImagesPreview'
import { LoadFailedPage } from '@/admin/components/LoadFailed'

interface FormState {
  name: string
  shortDescription: string
  description: string
  categoryId: string
  brandId: string
  sku: string
  price: string
  stock: string
  manageStock: boolean
  active: boolean
  isFeatured: boolean
  isOnSale: boolean
  salePrice: string
  // En el formato de <input type="datetime-local">, en la hora local del navegador.
  saleStartsAt: string
  saleEndsAt: string
  weight: string
  pickupOnly: boolean
}

const EMPTY_FORM: FormState = {
  name: '',
  shortDescription: '',
  description: '',
  categoryId: '',
  brandId: '',
  sku: '',
  price: '',
  stock: '0',
  manageStock: true,
  active: true,
  isFeatured: false,
  isOnSale: false,
  salePrice: '',
  saleStartsAt: '',
  saleEndsAt: '',
  weight: '',
  pickupOnly: false,
}

const NO_LOCKS: ReadonlySet<PosOwnedField> = new Set()

// Radix no acepta una opción con valor vacío.
const NO_BRAND = 'none'

function addBrand(brands: BrandRef[], brand: BrandRef): BrandRef[] {
  if (brands.some((b) => b.id === brand.id)) return brands
  return [...brands, brand].sort((a, b) => a.name.localeCompare(b.name, 'es'))
}

// ISO del backend → valor de datetime-local en la hora del navegador, sin segundos.
function toLocalInput(iso: string | null): string {
  if (!iso) return ''
  const date = new Date(iso)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`
}

// Los mismos rechazos que ProductServiceImpl.checkSale, para avisar antes de enviar. El backend los hace
// cumplir igual. Una oferta apagada no se valida: queda guardada para volver a encenderla.
function saleError(form: Pick<FormState, 'isOnSale' | 'salePrice' | 'price' | 'saleStartsAt' | 'saleEndsAt'>): string | null {
  if (!form.isOnSale) return null
  const sale = Number(form.salePrice)
  if (!form.salePrice || !(sale > 0)) return 'El precio de oferta debe ser mayor que 0'
  if (!(sale < Number(form.price))) return 'El precio de oferta debe ser menor que el precio normal'
  if (form.saleStartsAt && form.saleEndsAt && new Date(form.saleEndsAt) <= new Date(form.saleStartsAt)) {
    return 'La fecha de término de la oferta debe ser posterior a la de inicio'
  }
  return null
}

function discountLabel(price: string, salePrice: string): string | null {
  const regular = Number(price)
  const sale = Number(salePrice)
  if (!(regular > 0) || !(sale > 0) || sale >= regular) return null
  return `${Math.round(((regular - sale) / regular) * 100)}% de descuento`
}

// POS-2. Bajo cada campo que gestiona UvoPOS, enlazado con aria-describedby: fuera del Label, para que el
// nombre accesible del campo siga siendo solo su etiqueta.
function PosHint({ field, viaCommand = false }: { field: PosOwnedField; viaCommand?: boolean }) {
  return (
    <p id={`${field}-pos-hint`} className="text-xs text-muted-foreground">
      {viaCommand ? 'Se envía a UvoPOS al guardar; la tienda lo cambia cuando el POS lo confirma' : 'Lo gestiona UvoPOS'}
    </p>
  )
}

const NO_OWNERSHIP: PosOwnershipDto = { lockedFields: [] }

export default function ProductForm() {
  const { id } = useParams()
  const isEdit = Boolean(id)
  const navigate = useNavigate()

  const [categories, setCategories] = useState<CategoryDto[]>([])
  const [form, setForm] = useState<FormState>(EMPTY_FORM)
  const [featuredImage, setFeaturedImage] = useState<File | null>(null)
  const [galleryImages, setGalleryImages] = useState<File[]>([])
  // Los campos de archivo no se pueden vaciar desde el estado: se rehacen cambiándoles la key. Uno por campo, porque
  // «Quitar» en la vista previa vacía solo el suyo.
  const [featuredInputKey, setFeaturedInputKey] = useState(0)
  const [galleryInputKey, setGalleryInputKey] = useState(0)
  // Kept as full DTOs, not just urls: `id` is what the delete endpoint needs and `isFeatured` is
  // what tells the admin which photo the storefront and the product listing actually show.
  const [existingImages, setExistingImages] = useState<ProductImageDto[]>([])
  const [loading, setLoading] = useState(isEdit)
  const [loadFailed, setLoadFailed] = useState(false)
  // Sube con «Reintentar»: vuelve a pedir lo que no cargó.
  const [attempt, setAttempt] = useState(0)
  const [saving, setSaving] = useState(false)
  const [removingImageId, setRemovingImageId] = useState<number | null>(null)
  // POS-2. Los campos que gestiona UvoPOS en este producto: se muestran bloqueados y no se envían. Un producto
  // nuevo no tiene mapeo, así que al crear no hay ninguno.
  const [posLocked, setPosLocked] = useState<ReadonlySet<PosOwnedField>>(NO_LOCKS)
  // F4 (S3). Los del POS que esta persona edita mediante comando, y el cambio que espera a UvoPOS.
  const [posCommandFields, setPosCommandFields] = useState<ReadonlySet<PosOwnedField>>(NO_LOCKS)
  const [posCommand, setPosCommand] = useState<PosPendingCommand | null>(null)
  const posMarked = (field: PosOwnedField) => posLocked.has(field) || posCommandFields.has(field)
  // S4: el producto no está en UvoPOS y se puede crear ahí. S6: su stock se ajusta en el POS desde aquí.
  const [canPublish, setCanPublish] = useState(false)
  const [canAdjustStock, setCanAdjustStock] = useState(false)
  const [adjustOpen, setAdjustOpen] = useState(false)
  const [publishing, setPublishing] = useState(false)
  // S4, al crear: si la tienda puede crear productos en UvoPOS, se ofrece y viene marcado.
  const [canCreateInPos, setCanCreateInPos] = useState(false)
  const [createInPos, setCreateInPos] = useState(true)
  // Las variantes de un producto con variantes: las edita VariationsEditor (Etapa 1 por rubro), que también las
  // vincula a sus Productos del POS (IMP-08).
  const [variations, setVariations] = useState<ProductVariationDto[]>([])
  // Un producto con variantes no usa la oferta del producto: la rebaja va en cada variante. Al crear lo elige el
  // comerciante; al editar no cambia (decisión 4 del plan por rubro: un simple no se convierte).
  const [isVariable, setIsVariable] = useState(false)
  // Etapa 2 por rubro. La marca y las características son de la tienda: también se editan en un producto del POS.
  const [brands, setBrands] = useState<BrandRef[]>([])
  const [brandDialogOpen, setBrandDialogOpen] = useState(false)
  const [newBrandName, setNewBrandName] = useState('')
  const [creatingBrand, setCreatingBrand] = useState(false)
  const createBrandRef = useRef<HTMLButtonElement>(null)
  const [specRows, setSpecRows] = useState<SpecRow[]>([])
  const [specNames, setSpecNames] = useState<string[]>([])
  const [suggestedSpecs, setSuggestedSpecs] = useState<string[]>([])
  // Etapa 5 por rubro. La tienda cobra envío y no tiene ningún retiro con tarifa: un producto «solo retiro» no se podría
  // comprar.
  const [noPickupMethod, setNoPickupMethod] = useState(false)

  useEffect(() => {
    adminApi.categories.list().then(setCategories).catch(() => toast.error('No se pudieron cargar las categorías'))
    adminApi.brands
      .list()
      // Se suman a la del producto, que pudo llegar antes.
      .then((list) => setBrands((prev) => prev.reduce(addBrand, list)))
      .catch(() => toast.error('No se pudieron cargar las marcas'))
    // Solo son sugerencias: sin ellas se escribe igual.
    adminApi.products.specNames().then(setSpecNames).catch(() => {})
    adminApi.products.specSuggestions().then(setSuggestedSpecs).catch(() => {})
    // Lo que ve el comprador: los métodos activos con alguna tarifa. Con el envío apagado no se elige cómo recibir el pedido.
    // Si la consulta falla, no se avisa nada.
    Promise.all([api.storeSettings.get(), api.shipping.methods()])
      .then(([settings, methods]) => setNoPickupMethod(settings.shippingEnabled && !methods.some((method) => method.pickup)))
      .catch(() => {})
  }, [])

  useEffect(() => {
    if (id) return
    adminApi.products
      .posCapabilities()
      .then((capabilities) => setCanCreateInPos(capabilities.createProducts))
      .catch(() => setCanCreateInPos(false))
  }, [id])

  useEffect(() => {
    if (!id) return
    // Si esto falla, el formulario queda sin bloqueos: el backend rechaza igual cualquier cambio a lo que es
    // del POS, y el aviso dice por qué los campos no salen bloqueados.
    const ownership = adminApi.products
      .posOwnership(Number(id))
      .catch(() => {
        toast.error('No se pudo saber qué campos gestiona UvoPOS')
        return NO_OWNERSHIP
      })
    Promise.all([adminApi.products.getById(Number(id)), ownership, adminApi.products.pricing(Number(id))])
      .then(([product, ownershipDto, pricing]) => {
        applyOwnership(ownershipDto)
        setForm({
          name: product.name,
          shortDescription: product.shortDescription ?? '',
          description: product.description ?? '',
          categoryId: product.category ? String(product.category.id) : '',
          brandId: product.brand ? String(product.brand.id) : '',
          sku: product.sku ?? '',
          // El precio normal sale de /pricing: product.price es el vigente, con la oferta ya aplicada, y
          // guardarlo como precio normal dejaría el de oferta en su lugar.
          price: pricing.regularPrice != null ? String(pricing.regularPrice) : '',
          stock: String(product.stock),
          manageStock: product.manageStock,
          active: product.active,
          isFeatured: product.featured,
          isOnSale: pricing.onSale,
          salePrice: pricing.salePrice != null ? String(pricing.salePrice) : '',
          saleStartsAt: toLocalInput(pricing.saleStartsAt),
          saleEndsAt: toLocalInput(pricing.saleEndsAt),
          weight: product.weight ? String(product.weight) : '',
          pickupOnly: product.pickupOnly,
        })
        const brand = product.brand
        if (brand) setBrands((prev) => addBrand(prev, brand))
        setSpecRows(toRows(product.specs))
        setExistingImages(product.images)
        setIsVariable(product.productType === 'variable')
        setVariations(product.productType === 'variable' ? product.variations : [])
        setLoadFailed(false)
      })
      .catch(() => {
        setLoadFailed(true)
        toast.error('No se pudo cargar el producto')
      })
      .finally(() => setLoading(false))
  }, [id, attempt])

  function retryLoad() {
    setLoadFailed(false)
    setLoading(true)
    setAttempt((count) => count + 1)
  }

  function applyOwnership(dto: PosOwnershipDto) {
    setPosLocked(new Set(dto.lockedFields))
    setPosCommandFields(new Set(dto.commandFields ?? []))
    setPosCommand(dto.command ?? null)
    setCanPublish(Boolean(dto.canPublish))
    setCanAdjustStock(Boolean(dto.canAdjustStock))
  }

  async function handlePublish() {
    if (!id) return
    setPublishing(true)
    try {
      await handleCommandChange(await adminApi.products.publishToPos(Number(id)))
      toast.success('Enviado a UvoPOS')
    } catch (err) {
      toast.error((err as { message?: string })?.message ?? 'No se pudo crear en UvoPOS')
    } finally {
      setPublishing(false)
    }
  }

  // Tras resolver o descartar un cambio, el producto puede haber tomado los valores del POS: se recargan.
  async function handleCommandChange(dto: PosOwnershipDto) {
    applyOwnership(dto)
    if (!id) return
    try {
      const [product, pricing] = await Promise.all([
        adminApi.products.getById(Number(id)),
        adminApi.products.pricing(Number(id)),
      ])
      setForm((current) => ({
        ...current,
        name: product.name,
        sku: product.sku ?? '',
        price: pricing.regularPrice != null ? String(pricing.regularPrice) : current.price,
        stock: String(product.stock),
      }))
    } catch {
      toast.error('No se pudo recargar el producto')
    }
  }

  function buildFormData(): FormData {
    const data = new FormData()
    // POS-2: lo que gestiona UvoPOS no se envía, y el backend lo conserva. Reenviar el valor leído al cargar
    // la página no serviría: el stock puede haber cambiado por una venta o por el POS, y el backend lo
    // rechazaría como un cambio que nadie hizo.
    const appendUnlessLocked = (field: PosOwnedField, value: string) => {
      if (!posLocked.has(field)) data.append(field, value)
    }
    data.append('productType', isVariable ? 'variable' : 'simple')
    appendUnlessLocked('name', form.name)
    data.append('shortDescription', form.shortDescription)
    appendUnlessLocked('description', form.description)
    if (form.categoryId) data.append('categoryId', form.categoryId)
    // Sin brandId, el producto queda sin marca.
    if (form.brandId) data.append('brandId', form.brandId)
    // Todas en un solo campo: Tomcat rechaza un formulario de más de 50 partes, y con dos por característica bastarían
    // unas quince para no poder guardar.
    data.append('specs', JSON.stringify(filledSpecs(specRows)))
    data.append('active', String(form.active))
    data.append('isFeatured', String(form.isFeatured))
    data.append('isNew', 'false')
    data.append('sortOrder', '0')
    // La oferta se envía aunque esté apagada, para que quede guardada y se pueda volver a encender. El
    // porcentaje no se envía: lo calcula el backend. Las fechas van en ISO (UTC); vacías, sin fecha.
    data.append('isOnSale', String(form.isOnSale && !isVariable))
    if (form.salePrice) data.append('salePrice', form.salePrice)
    if (form.saleStartsAt) data.append('saleStartsAt', new Date(form.saleStartsAt).toISOString())
    if (form.saleEndsAt) data.append('saleEndsAt', new Date(form.saleEndsAt).toISOString())
    // Un producto con variantes no tiene SKU, precio ni stock propios: el backend los resume de sus variantes.
    if (!isVariable) {
      appendUnlessLocked('sku', form.sku)
      appendUnlessLocked('price', form.price || '0')
      appendUnlessLocked('stock', form.stock || '0')
      appendUnlessLocked('manageStock', String(form.manageStock))
      // Etapa 5 por rubro. Si no viene, el backend conserva el guardado: para borrarlo hay que mandar 0.
      data.append('weight', form.weight || '0')
    }
    data.append('pickupOnly', String(form.pickupOnly))
    // Sent on both create and update: PUT /api/admin/products/{id} accepts them and
    // ProductServiceImpl.updateProduct persists them, so photos can be added or replaced after
    // creation. Empty inputs mean nothing is sent, and nothing changes.
    if (featuredImage) data.append('featuredImage', featuredImage)
    galleryImages.forEach((file) => data.append('images', file))
    return data
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const invalidSale = isVariable ? null : saleError(form)
    if (invalidSale) {
      toast.error(invalidSale)
      return
    }
    const invalidSpecs = specsError(specRows)
    if (invalidSpecs) {
      toast.error(invalidSpecs)
      return
    }
    setSaving(true)
    try {
      const data = buildFormData()
      if (isEdit) {
        await adminApi.products.update(Number(id), data)
        toast.success(
          posCommandFields.size > 0
            ? 'Producto actualizado. Lo del POS se ve en la tienda cuando UvoPOS lo confirma'
            : 'Producto actualizado',
        )
      } else {
        const created = await adminApi.products.create(data)
        if (isVariable) {
          // React conserva este formulario al pasar a la edición: sin olvidar las fotos ya subidas, el siguiente «Guardar»
          // las subía otra vez.
          setFeaturedImage(null)
          setGalleryImages([])
          setFeaturedInputKey((key) => key + 1)
          setGalleryInputKey((key) => key + 1)
          // Las variantes se agregan en la edición: el producto tiene que existir antes.
          toast.success('Producto creado. Ahora agrega sus variantes')
          navigate(`/admin/products/${created.id}/edit`)
          return
        }
        toast.success('Producto creado')
        if (canCreateInPos && createInPos) {
          try {
            await adminApi.products.publishToPos(created.id)
            toast.success('Enviado a UvoPOS')
          } catch (err) {
            const reason = (err as { message?: string })?.message
            toast.error(`El producto se creó en la tienda, pero no en UvoPOS${reason ? `: ${reason}` : ''}`)
          }
        }
      }
      navigate('/admin/products')
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo guardar el producto')
    } finally {
      setSaving(false)
    }
  }

  async function handleCreateBrand(event: FormEvent) {
    event.preventDefault()
    const name = newBrandName.trim()
    if (!name) {
      toast.error('Escribe el nombre de la marca')
      return
    }
    setCreatingBrand(true)
    try {
      const created = await adminApi.brands.create({ name })
      setBrands((prev) => addBrand(prev, created))
      setForm((prev) => ({ ...prev, brandId: String(created.id) }))
      setBrandDialogOpen(false)
      toast.success(`Marca «${created.name}» creada. Guarda el producto para asignársela`)
    } catch (err) {
      toast.error((err as { message?: string } | null)?.message ?? 'No se pudo crear la marca')
    } finally {
      setCreatingBrand(false)
    }
  }

  async function handleRemoveImage(imageId: number) {
    if (!id) return
    setRemovingImageId(imageId)
    try {
      // The endpoint returns the refreshed product, so the gallery (including which image was
      // promoted to featured after deleting the featured one) comes straight from the response.
      const product = await adminApi.products.removeImage(Number(id), imageId)
      setExistingImages(product.images)
      // Las variantes que usaban esa foto quedan sin foto (el archivo ya no existe).
      if (product.productType === 'variable') setVariations(product.variations)
      toast.success('Imagen eliminada')
    } catch {
      toast.error('No se pudo eliminar la imagen')
    } finally {
      setRemovingImageId(null)
    }
  }

  if (loading) {
    return <p className="text-muted-foreground">Cargando…</p>
  }

  // isEdit: al volver atrás a «Nuevo producto», React conserva este formulario y su falla.
  if (isEdit && loadFailed) {
    return (
      <LoadFailedPage
        title="Editar producto"
        message="No se pudo cargar el producto."
        backLabel="Volver a los productos"
        onBack={() => navigate('/admin/products')}
        onRetry={retryLoad}
      />
    )
  }

  return (
    <div className="flex flex-col gap-4">
      <h1 className="text-2xl font-semibold">{isEdit ? 'Editar producto' : 'Nuevo producto'}</h1>
      {posLocked.size + posCommandFields.size > 0 && (
        <p className="text-sm text-muted-foreground">
          {posCommandFields.size > 0
            ? 'Este producto se sincroniza con UvoPOS. El nombre, el SKU y el precio se envían al POS al guardar; los demás campos marcados se cambian en el POS.'
            : 'Este producto se sincroniza con UvoPOS. Los campos marcados se cambian en el POS y llegan solos a la tienda; el resto se edita aquí.'}
        </p>
      )}
      {posCommand && id && (
        <PosCommandStatus productId={Number(id)} command={posCommand} onChange={handleCommandChange} />
      )}
      {canPublish && id && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border p-3 text-sm">
          <p className="text-muted-foreground">
            Este producto está solo en la tienda. Créalo en UvoPOS para vender su stock también en el mostrador.
          </p>
          <Button type="button" variant="outline" size="sm" disabled={publishing} onClick={handlePublish}>
            Crear en UvoPOS
          </Button>
        </div>
      )}
      {id && (
        <PosStockAdjustDialog
          productId={Number(id)}
          stock={Number(form.stock) || 0}
          open={adjustOpen}
          onOpenChange={setAdjustOpen}
          onDone={handleCommandChange}
        />
      )}

      <form className="flex flex-col gap-4" onSubmit={handleSubmit}>
        <Card>
          <CardHeader>
            <CardTitle>Información general</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            {!isEdit && (
              <fieldset className="flex flex-col gap-2">
                <legend className="mb-2 text-sm font-medium">Tipo de producto</legend>
                <label className="flex items-start gap-2 text-sm">
                  <input
                    type="radio"
                    name="productType"
                    className="mt-1 size-4"
                    checked={!isVariable}
                    onChange={() => setIsVariable(false)}
                  />
                  <span>
                    <span className="font-medium">Producto simple</span>
                    <span className="block text-muted-foreground">Un solo precio y un solo stock.</span>
                  </span>
                </label>
                <label className="flex items-start gap-2 text-sm">
                  <input
                    type="radio"
                    name="productType"
                    className="mt-1 size-4"
                    checked={isVariable}
                    onChange={() => setIsVariable(true)}
                  />
                  <span>
                    <span className="font-medium">Con variantes</span>
                    <span className="block text-muted-foreground">
                      Tallas, colores u otras opciones, cada una con su precio y su stock. El tipo no se puede cambiar
                      después.
                    </span>
                  </span>
                </label>
              </fieldset>
            )}
            <div className="flex flex-col gap-2">
              <Label htmlFor="name">Nombre</Label>
              <Input
                id="name"
                required
                value={form.name}
                disabled={posLocked.has('name')}
                aria-describedby={posMarked('name') ? 'name-pos-hint' : undefined}
                onChange={(event) => setForm({ ...form, name: event.target.value })}
              />
              {posMarked('name') && <PosHint field="name" viaCommand={posCommandFields.has('name')} />}
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="shortDescription">Descripción corta</Label>
              <Input
                id="shortDescription"
                value={form.shortDescription}
                onChange={(event) => setForm({ ...form, shortDescription: event.target.value })}
              />
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="description">Descripción</Label>
              <Textarea
                id="description"
                rows={4}
                value={form.description}
                disabled={posLocked.has('description')}
                aria-describedby={posLocked.has('description') ? 'description-pos-hint' : undefined}
                onChange={(event) => setForm({ ...form, description: event.target.value })}
              />
              {posLocked.has('description') && <PosHint field="description" />}
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="category">Categoría</Label>
              <Select
                value={form.categoryId || undefined}
                onValueChange={(value) => setForm({ ...form, categoryId: value })}
              >
                <SelectTrigger id="category">
                  <SelectValue placeholder="Sin categoría" />
                </SelectTrigger>
                <SelectContent>
                  {categories.map((category) => (
                    <SelectItem key={category.id} value={String(category.id)}>
                      {category.name}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="brand">Marca</Label>
              <div className="flex flex-wrap items-center gap-2">
                <Select
                  value={form.brandId || NO_BRAND}
                  onValueChange={(value) => {
                    // Al elegir una marca recién creada, Radix avisa un valor vacío antes de conocer la opción nueva:
                    // sin esto, la marca se borraba sola. «Sin marca» llega como NO_BRAND, nunca vacío.
                    if (!value) return
                    setForm((prev) => ({ ...prev, brandId: value === NO_BRAND ? '' : value }))
                  }}
                >
                  <SelectTrigger id="brand">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value={NO_BRAND}>Sin marca</SelectItem>
                    {brands.map((brand) => (
                      <SelectItem key={brand.id} value={String(brand.id)}>
                        {brand.name}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
                <Button
                  ref={createBrandRef}
                  type="button"
                  variant="outline"
                  onClick={() => {
                    setNewBrandName('')
                    setBrandDialogOpen(true)
                  }}
                >
                  Crear marca
                </Button>
              </div>
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Características</CardTitle>
          </CardHeader>
          <CardContent>
            <SpecsEditor rows={specRows} names={specNames} suggested={suggestedSpecs} onChange={setSpecRows} />
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Precio e inventario</CardTitle>
          </CardHeader>
          {isVariable ? (
            <CardContent>
              <p className="text-sm text-muted-foreground">
                {isEdit
                  ? 'El SKU, el precio y el stock van en cada variante, más abajo. El precio que muestra la tienda es el de la variante activa más barata, y el stock es la suma.'
                  : 'El SKU, el precio y el stock van en cada variante. Después de guardar, agrega las variantes.'}
              </p>
            </CardContent>
          ) : (
          <CardContent className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div className="flex flex-col gap-2">
              <Label htmlFor="sku">SKU</Label>
              <Input
                id="sku"
                value={form.sku}
                disabled={posLocked.has('sku')}
                aria-describedby={posMarked('sku') ? 'sku-pos-hint' : undefined}
                onChange={(event) => setForm({ ...form, sku: event.target.value })}
              />
              {posMarked('sku') && <PosHint field="sku" viaCommand={posCommandFields.has('sku')} />}
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="price">Precio</Label>
              <Input
                id="price"
                type="number"
                min="0"
                step="1"
                value={form.price}
                disabled={posLocked.has('price')}
                aria-describedby={posMarked('price') ? 'price-pos-hint' : undefined}
                onChange={(event) => setForm({ ...form, price: event.target.value })}
              />
              {posMarked('price') && <PosHint field="price" viaCommand={posCommandFields.has('price')} />}
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="stock">Stock</Label>
              <Input
                id="stock"
                type="number"
                min="0"
                step="1"
                value={form.stock}
                disabled={posLocked.has('stock')}
                aria-describedby={posLocked.has('stock') ? 'stock-pos-hint' : undefined}
                onChange={(event) => setForm({ ...form, stock: event.target.value })}
              />
              {posLocked.has('stock') && <PosHint field="stock" />}
              {canAdjustStock && id && (
                <Button type="button" variant="outline" size="sm" className="self-start" onClick={() => setAdjustOpen(true)}>
                  Ajustar stock
                </Button>
              )}
            </div>
            <div className="flex flex-col gap-2">
              <div className="flex items-center justify-between rounded-md border px-3 py-2">
                <Label htmlFor="manageStock">Gestionar stock</Label>
                <Switch
                  id="manageStock"
                  checked={form.manageStock}
                  disabled={posLocked.has('manageStock')}
                  aria-describedby={posLocked.has('manageStock') ? 'manageStock-pos-hint' : undefined}
                  onCheckedChange={(checked) => setForm({ ...form, manageStock: checked })}
                />
              </div>
              {posLocked.has('manageStock') && <PosHint field="manageStock" />}
            </div>
          </CardContent>
          )}
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Oferta</CardTitle>
          </CardHeader>
          {isVariable ? (
            <CardContent>
              <p className="text-sm text-muted-foreground">
                Este producto tiene variantes: para rebajar una variante, llena su «Precio normal» (el precio tachado)
                en la tabla de variantes.
              </p>
            </CardContent>
          ) : (
            <CardContent className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div className="flex items-center justify-between rounded-md border px-3 py-2 sm:col-span-2">
                <Label htmlFor="isOnSale">En oferta</Label>
                <Switch
                  id="isOnSale"
                  checked={form.isOnSale}
                  onCheckedChange={(checked) => setForm({ ...form, isOnSale: checked })}
                />
              </div>
              <div className="flex flex-col gap-2">
                <Label htmlFor="salePrice">Precio de oferta</Label>
                <Input
                  id="salePrice"
                  type="number"
                  min="1"
                  step="1"
                  value={form.salePrice}
                  required={form.isOnSale}
                  aria-describedby="salePrice-discount"
                  onChange={(event) => setForm({ ...form, salePrice: event.target.value })}
                />
                <p id="salePrice-discount" className="text-xs text-muted-foreground" aria-live="polite">
                  {discountLabel(form.price, form.salePrice) ?? 'Debe ser menor que el precio normal'}
                </p>
              </div>
              <div className="hidden sm:block" />
              <div className="flex flex-col gap-2">
                <Label htmlFor="saleStartsAt">Desde (opcional)</Label>
                <Input
                  id="saleStartsAt"
                  type="datetime-local"
                  value={form.saleStartsAt}
                  onChange={(event) => setForm({ ...form, saleStartsAt: event.target.value })}
                />
              </div>
              <div className="flex flex-col gap-2">
                <Label htmlFor="saleEndsAt">Hasta (opcional)</Label>
                <Input
                  id="saleEndsAt"
                  type="datetime-local"
                  value={form.saleEndsAt}
                  onChange={(event) => setForm({ ...form, saleEndsAt: event.target.value })}
                />
              </div>
              <p className="text-xs text-muted-foreground sm:col-span-2">
                Sin fechas, la oferta rige mientras esté encendida. Fuera de las fechas se cobra el precio normal y
                el producto no aparece en «Ofertas».
              </p>
            </CardContent>
          )}
        </Card>

        {/* Es de la tienda: también se edita en un producto de UvoPOS. */}
        <Card>
          <CardHeader>
            <CardTitle>Despacho</CardTitle>
          </CardHeader>
          <CardContent className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div className="flex flex-col gap-2">
              <div className="flex items-center justify-between rounded-md border px-3 py-2">
                <Label htmlFor="pickupOnly">Solo retiro en tienda</Label>
                <Switch
                  id="pickupOnly"
                  checked={form.pickupOnly}
                  aria-describedby="pickupOnly-hint"
                  onCheckedChange={(checked) => setForm({ ...form, pickupOnly: checked })}
                />
              </div>
              <p id="pickupOnly-hint" className="text-xs text-muted-foreground">
                Para lo que no se puede despachar. Quien lo lleve retira todo su pedido en la tienda.
              </p>
            </div>
            {isVariable ? (
              <p className="text-sm text-muted-foreground">El peso va en cada variante.</p>
            ) : (
              <div className="flex flex-col gap-2">
                <Label htmlFor="weight">Peso (kg)</Label>
                <Input
                  id="weight"
                  type="number"
                  min="0"
                  step="0.01"
                  value={form.weight}
                  aria-describedby="weight-hint"
                  onChange={(event) => setForm({ ...form, weight: event.target.value })}
                />
                <p id="weight-hint" className="text-xs text-muted-foreground">
                  Lo usan las tarifas de envío por peso. Vacío cuenta como 0 kg.
                </p>
              </div>
            )}
            <div role="status" className="sm:col-span-2 empty:hidden">
              {form.pickupOnly && noPickupMethod && (
                <p className="rounded-md border border-border bg-muted p-3 text-sm">
                  Tu tienda no tiene un método de retiro con tarifa. Nadie podrá comprar este producto hasta que crees uno en
                  «Métodos de envío» y le pongas una tarifa.
                </p>
              )}
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Visibilidad</CardTitle>
          </CardHeader>
          <CardContent className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div className="rounded-md border px-3 py-2">
              <div className="flex items-center justify-between">
                <Label htmlFor="active">Activo</Label>
                <Switch
                  id="active"
                  checked={form.active}
                  disabled={posLocked.has('active')}
                  aria-describedby={posMarked('active') ? 'active-pos-hint' : undefined}
                  onCheckedChange={(checked) => setForm({ ...form, active: checked })}
                />
              </div>
              {/* F6. En la v2 la publicación la decide UvoPOS: se pide con el guardado o se cambia en el POS. */}
              {posMarked('active') && <PosHint field="active" viaCommand={posCommandFields.has('active')} />}
            </div>
            <div className="flex items-center justify-between rounded-md border px-3 py-2">
              <Label htmlFor="isFeatured">Destacado</Label>
              <Switch
                id="isFeatured"
                checked={form.isFeatured}
                onCheckedChange={(checked) => setForm({ ...form, isFeatured: checked })}
              />
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Imágenes</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            {existingImages.length > 0 && (
              <div className="flex flex-wrap gap-3">
                {existingImages.map((image, index) => (
                  <div key={image.id} className="flex flex-col items-center gap-1">
                    <img src={image.url} alt={image.alt || `Imagen ${index + 1} del producto`} loading="lazy" className="size-20 rounded object-cover" />
                    {image.isFeatured && (
                      <span className="text-xs text-muted-foreground">Destacada</span>
                    )}
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      disabled={removingImageId === image.id}
                      onClick={() => handleRemoveImage(image.id)}
                    >
                      {removingImageId === image.id ? 'Quitando…' : 'Quitar'}
                    </Button>
                  </div>
                ))}
              </div>
            )}
            <div className="flex flex-col gap-2">
              <div className="flex items-center gap-1">
                <Label htmlFor="featuredImage">
                  {existingImages.some((image) => image.isFeatured) ? 'Reemplazar destacada' : 'Imagen destacada'}
                </Label>
                <ImageHelp label="Imagen destacada" kind="product" />
              </div>
              <Input
                key={`featured-${featuredInputKey}`}
                id="featuredImage"
                type="file"
                accept="image/*"
                aria-describedby="featuredImage-hint"
                onChange={(event) => setFeaturedImage(event.target.files?.[0] ?? null)}
              />
              <ImageHint id="featuredImage-hint" kind="product" />
              <NewImagesPreview
                files={featuredImage ? [featuredImage] : []}
                label="Nueva imagen destacada"
                note={
                  existingImages.some((image) => image.isFeatured)
                    ? 'Reemplaza a la destacada actual al guardar.'
                    : 'Nueva destacada, sin guardar.'
                }
                onRemove={() => {
                  setFeaturedImage(null)
                  setFeaturedInputKey((key) => key + 1)
                }}
              />
            </div>
            <div className="flex flex-col gap-2">
              <div className="flex items-center gap-1">
                <Label htmlFor="images">{isEdit ? 'Añadir a galería' : 'Galería'}</Label>
                <ImageHelp label="Galería" kind="productGallery" />
              </div>
              <Input
                key={`gallery-${galleryInputKey}`}
                id="images"
                type="file"
                accept="image/*"
                multiple
                aria-describedby="images-hint"
                onChange={(event) => {
                  // Se suman a las ya elegidas, que se ven en la vista previa y se quitan de a una. El campo se vacía
                  // para poder elegir de nuevo la misma foto: lo que se sube es lo de la vista previa.
                  const chosen = Array.from(event.target.files ?? [])
                  setGalleryImages((previous) => [...previous, ...chosen])
                  setGalleryInputKey((key) => key + 1)
                }}
              />
              <ImageHint id="images-hint" kind="productGallery" />
              <NewImagesPreview
                files={galleryImages}
                label="Fotos nuevas de la galería"
                note={
                  galleryImages.length === 1
                    ? '1 foto nueva, se sube al guardar.'
                    : `${galleryImages.length} fotos nuevas, se suben al guardar.`
                }
                onRemove={(index) => setGalleryImages((previous) => previous.filter((_, i) => i !== index))}
              />
            </div>
          </CardContent>
        </Card>

        {!isEdit && !isVariable && canCreateInPos && (
          <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={createInPos} onChange={(event) => setCreateInPos(event.target.checked)} />
            Crear también en UvoPOS (solo productos simples, con SKU)
          </label>
        )}

        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => navigate('/admin/products')}>
            Cancelar
          </Button>
          <Button type="submit" disabled={saving}>
            {saving ? 'Guardando…' : 'Guardar'}
          </Button>
        </div>
      </form>
      {isEdit && isVariable && (
        <VariationsEditor
          productId={Number(id)}
          variations={variations}
          images={existingImages}
          onVariationsChange={setVariations}
          onCommand={handleCommandChange}
        />
      )}

      {/* Fuera del formulario del producto: adentro, crear la marca también guardaría el producto. */}
      <Dialog open={brandDialogOpen} onOpenChange={setBrandDialogOpen}>
        <DialogContent
          onCloseAutoFocus={(event) => {
            event.preventDefault()
            createBrandRef.current?.focus()
          }}
        >
          <form className="flex flex-col gap-4" onSubmit={handleCreateBrand}>
            <DialogHeader>
              <DialogTitle>Crear marca</DialogTitle>
              <DialogDescription>Queda elegida en este producto y disponible para los demás.</DialogDescription>
            </DialogHeader>
            <div className="flex flex-col gap-2">
              <Label htmlFor="new-brand-name">Nombre de la marca</Label>
              <Input
                id="new-brand-name"
                required
                maxLength={80}
                value={newBrandName}
                onChange={(event) => setNewBrandName(event.target.value)}
              />
            </div>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setBrandDialogOpen(false)}>
                Cancelar
              </Button>
              <Button type="submit" disabled={creatingBrand}>
                {creatingBrand ? 'Creando…' : 'Crear'}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </div>
  )
}
