import { useEffect, useMemo, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { toast } from 'sonner'
import { Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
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
import type {
  Attribute,
  PosOwnershipDto,
  ProductImageDto,
  ProductVariationDto,
  VariationRequest,
} from '@/admin/types/admin'
import PosVariantLinks from '@/admin/pages/products/PosVariantLinks'

// Etapa 1 por rubro. Con más combinaciones, el producto se vuelve inmanejable en la tabla y en la ficha.
const MAX_COMBINATIONS = 100

const NATIVE_SELECT =
  'h-9 rounded-md border border-input bg-transparent px-2 text-base md:text-sm shadow-xs focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-50'

// Con ancho suficiente es una tabla; si no (un teléfono, una tableta vertical), cada variante es una ficha con sus campos
// hacia abajo. Manda el ancho del editor (@container) y no el de la pantalla, porque el menú lateral le quita espacio. En
// un teléfono, las columnas fijas dejaban 12 px para el precio y el stock.
//
// En la tabla, la combinación y las acciones quedan fijas a los lados: desplazada, se sigue viendo de qué fila se trata y
// su «Guardar». Con fondo propio, para que lo que pasa por debajo no se transparente.
const STICKY_START = '@2xl:sticky @2xl:left-0 @2xl:z-10 @2xl:border-r @2xl:bg-background'
const STICKY_END = '@2xl:sticky @2xl:right-0 @2xl:z-10 @2xl:border-l @2xl:bg-background'
const CELL = 'p-0 @2xl:table-cell @2xl:p-2'
const FIELD_CELL = `flex min-w-0 flex-col items-start gap-1 ${CELL}`

/** El nombre del campo en la ficha; en la tabla lo dice el encabezado. El lector de pantalla ya lo lee en cada campo. */
function CardLabel({ children }: { children: string }) {
  return (
    <span aria-hidden="true" className="text-xs text-muted-foreground @2xl:hidden">
      {children}
    </span>
  )
}

/** attributeId → valueId: una variante vista por sus valores. */
type Combination = Record<number, number>

interface RowDraft {
  sku: string
  price: string
  compareAtPrice: string
  stock: string
  weight: string
  imageId: string
  active: boolean
}

function errorMessage(err: unknown): string | undefined {
  return (err as { message?: string } | null)?.message
}

function comboKey(combo: Combination): string {
  return Object.entries(combo)
    .map(([attributeId, valueId]) => `${attributeId}:${valueId}`)
    .sort()
    .join('|')
}

// `attributeIds` va por el slug del atributo (lo mismo que lee la tienda); aquí se pasa a ids.
function combinationOf(variation: ProductVariationDto, attributes: Attribute[]): Combination {
  const combo: Combination = {}
  for (const attribute of attributes) {
    const valueId = variation.attributeIds?.[attribute.slug]
    if (valueId != null) combo[attribute.id] = valueId
  }
  return combo
}

function cartesian(groups: { attributeId: number; valueIds: number[] }[]): Combination[] {
  return groups.reduce<Combination[]>(
    (combos, group) => combos.flatMap((combo) => group.valueIds.map((valueId) => ({ ...combo, [group.attributeId]: valueId }))),
    [{}],
  )
}

/** «Rojo / M», en el orden de los atributos de la tienda (por nombre, como la ficha). */
function variationLabel(variation: ProductVariationDto, attributes: Attribute[]): string {
  const parts = attributes
    .map((attribute) => attribute.values.find((value) => value.id === variation.attributeIds?.[attribute.slug])?.value)
    .filter((value): value is string => Boolean(value))
  if (parts.length > 0) return parts.join(' / ')
  return Object.values(variation.attributes ?? {}).join(' / ') || variation.sku
}

function swatchOf(variation: ProductVariationDto, attributes: Attribute[]): string | null {
  for (const attribute of attributes) {
    if (attribute.type !== 'swatch') continue
    const value = attribute.values.find((v) => v.id === variation.attributeIds?.[attribute.slug])
    if (value?.colorHex) return value.colorHex
  }
  return null
}

/**
 * Las filas en el orden de los valores (Rojo / S, Rojo / M, Rojo / L, Azul / S…). El servidor no fija un orden, y al
 * guardar una fila esta saltaba al final de la tabla.
 */
function sortVariations(variations: ProductVariationDto[], attributes: Attribute[]): ProductVariationDto[] {
  const ranks = attributes.map((attribute) => {
    const ordered = [...attribute.values].sort(
      (a, b) => a.sortOrder - b.sortOrder || a.value.localeCompare(b.value, 'es') || a.id - b.id,
    )
    return { slug: attribute.slug, rank: new Map(ordered.map((value, index) => [value.id, index])) }
  })
  const key = (variation: ProductVariationDto) =>
    ranks.map(({ slug, rank }) => rank.get(variation.attributeIds?.[slug]) ?? Number.MAX_SAFE_INTEGER)
  return [...variations].sort((a, b) => {
    const ka = key(a)
    const kb = key(b)
    for (let i = 0; i < ka.length; i++) if (ka[i] !== kb[i]) return ka[i] - kb[i]
    return a.id - b.id
  })
}

function initialDraft(variation: ProductVariationDto, images: ProductImageDto[]): RowDraft {
  return {
    sku: variation.sku,
    price: String(variation.price),
    compareAtPrice: variation.compareAtPrice != null ? String(variation.compareAtPrice) : '',
    stock: String(variation.stock),
    weight: variation.weight != null ? String(variation.weight) : '',
    // La variante guarda la ruta de una foto de la galería: su URL es la misma.
    imageId: String(images.find((image) => image.url === variation.image)?.id ?? ''),
    active: variation.active,
  }
}

function sameDraft(a: RowDraft, b: RowDraft): boolean {
  return (Object.keys(a) as (keyof RowDraft)[]).every((key) => a[key] === b[key])
}

/**
 * Etapa 1 por rubro. Las variantes de un producto con variantes: elegir atributos y valores, generar las combinaciones
 * que falten y editar cada variante (precio, precio normal tachado, stock, peso, foto y si está activa). Las vinculadas a
 * UvoPOS conservan su SKU, su precio y su stock, que se envían nulos.
 */
export default function VariationsEditor({
  productId,
  variations,
  images,
  onVariationsChange,
  onCommand,
}: {
  productId: number
  variations: ProductVariationDto[]
  images: ProductImageDto[]
  onVariationsChange: (variations: ProductVariationDto[]) => void
  // F4: un cambio de una variante pedido a UvoPOS; el formulario muestra el producto con el cambio pendiente.
  onCommand?: (ownership: PosOwnershipDto) => void
}) {
  const headingRef = useRef<HTMLHeadingElement>(null)
  const [attributes, setAttributes] = useState<Attribute[] | null>(null)
  const [attributesFailed, setAttributesFailed] = useState(false)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)
  // null: todavía no se sabe cuáles están vinculadas a UvoPOS. Mostrarlas como no vinculadas dejaría vincular de nuevo una,
  // y eso le cambia su Producto del POS.
  const [links, setLinks] = useState<Record<number, number> | null>(null)
  const [linksFailed, setLinksFailed] = useState(false)
  const [linksAttempt, setLinksAttempt] = useState(0)
  const [selected, setSelected] = useState<Record<number, number[]>>({})
  const [newValues, setNewValues] = useState<Record<number, { value: string; color: string }>>({})
  const [generatePrice, setGeneratePrice] = useState('')
  const [progress, setProgress] = useState<{ done: number; total: number } | null>(null)
  const [edits, setEdits] = useState<Record<number, Partial<RowDraft>>>({})
  const [busyRow, setBusyRow] = useState<number | null>(null)
  const selectionReady = useRef(false)

  useEffect(() => {
    adminApi.attributes
      .list()
      .then(setAttributes)
      .catch(() => {
        toast.error('No se pudieron cargar los atributos')
        setAttributesFailed(true)
      })
  }, [attempt])

  useEffect(() => {
    adminApi.pos
      .variantLinks(productId)
      .then((list) => {
        const byVariation: Record<number, number> = {}
        list.forEach((link) => {
          byVariation[link.variationId] = link.posProductId
        })
        setLinks(byVariation)
      })
      .catch(() => {
        toast.error('No se pudo leer el vínculo de las variantes con UvoPOS')
        setLinksFailed(true)
      })
  }, [productId, linksAttempt])

  function retryAttributes() {
    setAttributesFailed(false)
    setAttempt((count) => count + 1)
  }

  function retryLinks() {
    setLinksFailed(false)
    setLinksAttempt((count) => count + 1)
  }

  const allAttributes = useMemo(() => attributes ?? [], [attributes])
  const rows = useMemo(() => sortVariations(variations, allAttributes), [variations, allAttributes])

  // Con variantes, los atributos quedan fijos: todas usan los mismos (el backend lo exige).
  const fixedAttributeIds = useMemo(() => {
    const ids = new Set<number>()
    variations.forEach((variation) => Object.keys(combinationOf(variation, allAttributes)).forEach((id) => ids.add(Number(id))))
    return ids
  }, [variations, allAttributes])
  const attributesFixed = fixedAttributeIds.size > 0
  const shownAttributes = attributesFixed ? allAttributes.filter((a) => fixedAttributeIds.has(a.id)) : allAttributes

  // Al cargar, quedan marcados los valores que ya usan las variantes.
  useEffect(() => {
    if (attributes === null || selectionReady.current) return
    selectionReady.current = true
    const initial: Record<number, number[]> = {}
    variations.forEach((variation) => {
      Object.entries(combinationOf(variation, attributes)).forEach(([attributeId, valueId]) => {
        const list = (initial[Number(attributeId)] ??= [])
        if (!list.includes(valueId)) list.push(valueId)
      })
    })
    setSelected(initial)
  }, [attributes, variations])

  const groups = shownAttributes
    .map((attribute) => ({
      attributeId: attribute.id,
      valueIds: attribute.values.filter((value) => (selected[attribute.id] ?? []).includes(value.id)).map((v) => v.id),
    }))
    .filter((group) => group.valueIds.length > 0)
  const everyFixedChosen = !attributesFixed || groups.length === fixedAttributeIds.size
  const combinations = groups.length > 0 && everyFixedChosen ? cartesian(groups) : []
  const existingKeys = new Set(variations.map((variation) => comboKey(combinationOf(variation, allAttributes))))
  const missing = combinations.filter((combo) => !existingKeys.has(comboKey(combo)))
  const tooMany = combinations.length > MAX_COMBINATIONS

  function toggleValue(attributeId: number, valueId: number, checked: boolean) {
    setSelected((prev) => {
      const current = prev[attributeId] ?? []
      return { ...prev, [attributeId]: checked ? [...current, valueId] : current.filter((id) => id !== valueId) }
    })
  }

  async function addValue(event: FormEvent, attribute: Attribute) {
    event.preventDefault()
    const draft = newValues[attribute.id] ?? { value: '', color: '#000000' }
    if (!draft.value.trim()) {
      toast.error(`Escribe el nuevo valor de ${attribute.name}`)
      return
    }
    try {
      const updated = await adminApi.attributes.createValue(attribute.id, {
        value: draft.value.trim(),
        colorHex: attribute.type === 'swatch' ? draft.color : null,
      })
      const before = new Set(attribute.values.map((value) => value.id))
      const created = updated.values.find((value) => !before.has(value.id))
      setAttributes((prev) => (prev ?? []).map((a) => (a.id === updated.id ? updated : a)))
      if (created) toggleValue(attribute.id, created.id, true)
      setNewValues((prev) => ({ ...prev, [attribute.id]: { value: '', color: draft.color } }))
      toast.success(`Valor «${draft.value.trim()}» agregado a ${attribute.name}`)
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo agregar el valor')
    }
  }

  async function generate() {
    const price = Number(generatePrice)
    if (!(price > 0)) {
      toast.error('Indica el precio de las variantes nuevas: debe ser mayor que 0')
      return
    }
    let created = 0
    try {
      for (const combo of missing) {
        setProgress({ done: created, total: missing.length })
        const product = await adminApi.products.variations.create(productId, {
          attributeValueIdsByAttributeId: combo,
          price,
          stock: 0,
        })
        onVariationsChange(product.variations)
        created++
      }
      toast.success(created === 1 ? 'Se creó 1 variante' : `Se crearon ${created} variantes`)
    } catch (err) {
      // Se detiene en la primera que falla: las anteriores ya quedaron creadas, y se dice cuántas.
      const done = created === 0 ? '' : created === 1 ? 'Se creó 1 variante. ' : `Se crearon ${created} variantes. `
      toast.error(`${done}${errorMessage(err) ?? 'No se pudo crear la variante'}`)
    } finally {
      setProgress(null)
    }
  }

  function draftOf(variation: ProductVariationDto): RowDraft {
    return { ...initialDraft(variation, images), ...edits[variation.id] }
  }

  function edit(variation: ProductVariationDto, change: Partial<RowDraft>) {
    setEdits((prev) => ({ ...prev, [variation.id]: { ...prev[variation.id], ...change } }))
  }

  async function save(variation: ProductVariationDto) {
    const draft = draftOf(variation)
    const locked = links === null || links[variation.id] != null
    if (!locked && !(Number(draft.price) > 0)) {
      toast.error('El precio de la variante debe ser mayor que 0')
      return
    }
    // Una variante vinculada, o que no se sabe si lo está, no envía SKU, precio ni stock: son del POS, y el backend
    // conserva los guardados.
    const request: VariationRequest = {
      sku: locked ? null : draft.sku.trim(),
      price: locked ? null : Number(draft.price),
      stock: locked ? null : Number(draft.stock || 0),
      compareAtPrice: draft.compareAtPrice ? Number(draft.compareAtPrice) : null,
      weight: draft.weight ? Number(draft.weight) : null,
      imageId: draft.imageId ? Number(draft.imageId) : null,
      active: draft.active,
    }
    setBusyRow(variation.id)
    try {
      const product = await adminApi.products.variations.update(productId, variation.id, request)
      onVariationsChange(product.variations)
      setEdits((prev) => {
        const next = { ...prev }
        delete next[variation.id]
        return next
      })
      toast.success('Variante guardada')
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo guardar la variante')
    } finally {
      setBusyRow(null)
    }
  }

  async function remove(variation: ProductVariationDto) {
    setBusyRow(variation.id)
    try {
      await adminApi.products.variations.delete(productId, variation.id)
      onVariationsChange(variations.filter((v) => v.id !== variation.id))
      toast.success('Variante eliminada')
      // La fila (y el botón que abrió el diálogo) ya no existe: el foco va al título del editor.
      headingRef.current?.focus()
    } catch (err) {
      // P. ej. «Esta variante tiene ventas: desactívala en lugar de eliminarla».
      toast.error(errorMessage(err) ?? 'No se pudo eliminar la variante')
    } finally {
      setBusyRow(null)
    }
  }

  const labelOf = (variation: ProductVariationDto) => variationLabel(variation, allAttributes)

  return (
    <div className="flex flex-col gap-4">
      <Card>
        <CardHeader>
          <h2 ref={headingRef} tabIndex={-1} className="text-lg font-semibold outline-none">
            Variantes
          </h2>
          <p className="text-sm text-muted-foreground">
            Cada combinación (por ejemplo, Rojo / M) es una variante con su propio precio y stock. El precio «desde» del
            producto es el de la variante activa más barata, y su stock es la suma.
          </p>
        </CardHeader>
        <CardContent className="flex flex-col gap-6">
          {attributesFailed && <LoadFailed message="No se pudieron cargar los atributos." onRetry={retryAttributes} />}
          {attributes === null && !attributesFailed && <p className="text-sm text-muted-foreground">Cargando atributos…</p>}
          {attributes !== null && attributes.length === 0 && (
            <p className="text-sm">
              Todavía no tienes atributos. Créalos en{' '}
              <Link to="/admin/attributes" className="font-medium underline">
                Atributos
              </Link>{' '}
              (por ejemplo, Talla y Color) y vuelve aquí.
            </p>
          )}

          {shownAttributes.length > 0 && (
            <section aria-labelledby="variant-values-title" className="flex flex-col gap-3">
              <h3 id="variant-values-title" className="text-sm font-medium">
                1. Elige los valores
              </h3>
              {attributesFixed && (
                <p className="text-sm text-muted-foreground">
                  Las variantes de este producto usan {shownAttributes.map((a) => a.name).join(' y ')}. Para cambiar
                  los atributos, elimina las variantes. Sí puedes agregar valores nuevos.
                </p>
              )}
              <div className="grid gap-3 md:grid-cols-2">
                {shownAttributes.map((attribute) => {
                  const draft = newValues[attribute.id] ?? { value: '', color: '#000000' }
                  return (
                    <fieldset key={attribute.id} className="flex flex-col gap-2 rounded-md border p-3">
                      <legend className="px-1 text-sm font-medium">{attribute.name}</legend>
                      {attribute.values.length === 0 && (
                        <p className="text-xs text-muted-foreground">Sin valores todavía.</p>
                      )}
                      <div className="flex flex-wrap gap-x-4 gap-y-2">
                        {attribute.values.map((value) => (
                          <label key={value.id} className="flex items-center gap-2 text-sm">
                            <input
                              type="checkbox"
                              className="size-4"
                              checked={(selected[attribute.id] ?? []).includes(value.id)}
                              onChange={(event) => toggleValue(attribute.id, value.id, event.target.checked)}
                            />
                            {value.colorHex && (
                              <span
                                aria-hidden="true"
                                className="inline-block size-4 rounded-full border"
                                style={{ backgroundColor: value.colorHex }}
                              />
                            )}
                            {value.value}
                          </label>
                        ))}
                      </div>
                      <form className="flex flex-wrap items-end gap-2" onSubmit={(event) => addValue(event, attribute)}>
                        <div className="flex flex-1 flex-col gap-1">
                          <Label htmlFor={`new-value-${attribute.id}`} className="text-xs">
                            Nuevo valor de {attribute.name}
                          </Label>
                          <Input
                            id={`new-value-${attribute.id}`}
                            value={draft.value}
                            onChange={(event) =>
                              setNewValues((prev) => ({ ...prev, [attribute.id]: { ...draft, value: event.target.value } }))
                            }
                          />
                        </div>
                        {attribute.type === 'swatch' && (
                          <div className="flex flex-col gap-1">
                            <Label htmlFor={`new-color-${attribute.id}`} className="text-xs">
                              Color
                            </Label>
                            <Input
                              id={`new-color-${attribute.id}`}
                              type="color"
                              className="w-14 p-1"
                              value={draft.color}
                              onChange={(event) =>
                                setNewValues((prev) => ({ ...prev, [attribute.id]: { ...draft, color: event.target.value } }))
                              }
                            />
                          </div>
                        )}
                        <Button type="submit" variant="outline" size="sm">
                          Agregar valor
                        </Button>
                      </form>
                    </fieldset>
                  )
                })}
              </div>
            </section>
          )}

          {shownAttributes.length > 0 && (
            <section aria-labelledby="variant-generate-title" className="flex flex-col gap-3">
              <h3 id="variant-generate-title" className="text-sm font-medium">
                2. Genera las combinaciones
              </h3>
              <div className="flex flex-wrap items-end gap-3">
                <div className="flex flex-col gap-1">
                  <Label htmlFor="generate-price">Precio de las variantes nuevas</Label>
                  <Input
                    id="generate-price"
                    type="number"
                    min="1"
                    step="1"
                    className="w-40"
                    value={generatePrice}
                    aria-describedby="generate-hint"
                    onChange={(event) => setGeneratePrice(event.target.value)}
                  />
                </div>
                <Button
                  type="button"
                  disabled={missing.length === 0 || tooMany || progress !== null}
                  onClick={generate}
                >
                  {missing.length === 0
                    ? 'Generar combinaciones'
                    : missing.length === 1
                      ? 'Generar 1 combinación'
                      : `Generar ${missing.length} combinaciones`}
                </Button>
              </div>
              <p id="generate-hint" className="text-xs text-muted-foreground" aria-live="polite">
                {progress
                  ? `Creando ${progress.done + 1} de ${progress.total}…`
                  : tooMany
                    ? `Son ${combinations.length} combinaciones: el máximo es ${MAX_COMBINATIONS}. Elige menos valores.`
                    : !everyFixedChosen
                      ? 'Elige al menos un valor de cada atributo.'
                      : combinations.length > 0 && missing.length === 0
                        ? 'Todas las combinaciones elegidas ya existen.'
                        : 'Se crean solo las que faltan, con stock 0 y SKU automático. Después ajusta cada una en la tabla.'}
              </p>
            </section>
          )}

          {variations.length > 0 && (
            <section aria-labelledby="variant-table-title" className="@container flex flex-col gap-3">
              <h3 id="variant-table-title" className="text-sm font-medium">
                3. Ajusta cada variante
              </h3>
              <p className="text-sm text-muted-foreground">
                «Precio normal» es el precio tachado: llénalo solo si la variante está rebajada. Una variante inactiva no
                se vende ni aparece en la tienda.
              </p>
              {linksFailed && (
                <LoadFailed
                  messageId="variant-links-failed"
                  message="No se pudo saber qué variantes están vinculadas a UvoPOS. Hasta saberlo, el SKU, el precio y el stock quedan bloqueados."
                  onRetry={retryLinks}
                />
              )}
              <div className="overflow-x-auto @2xl:rounded-md @2xl:border">
                <Table className="block @2xl:table">
                  <TableHeader className="hidden @2xl:table-header-group">
                    <TableRow>
                      <TableHead className={STICKY_START}>Combinación</TableHead>
                      <TableHead>SKU</TableHead>
                      <TableHead>Precio</TableHead>
                      <TableHead>Precio normal</TableHead>
                      <TableHead>Stock</TableHead>
                      <TableHead>Peso (kg)</TableHead>
                      <TableHead>Foto</TableHead>
                      <TableHead>Activa</TableHead>
                      <TableHead className={`${STICKY_END} text-right`}>Acciones</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody className="flex flex-col gap-3 @2xl:table-row-group [&_tr:last-child]:border @2xl:[&_tr:last-child]:border-0">
                    {rows.map((variation) => {
                      const label = labelOf(variation)
                      const draft = draftOf(variation)
                      const changed = !sameDraft(draft, initialDraft(variation, images))
                      const linked = links?.[variation.id] != null
                      const locked = links === null || linked
                      const hintId = `variation-${variation.id}-pos-hint`
                      const lockReason = linked ? hintId : linksFailed ? 'variant-links-failed' : undefined
                      const swatch = swatchOf(variation, allAttributes)
                      return (
                        <TableRow
                          key={variation.id}
                          className="grid grid-cols-2 gap-3 rounded-md border p-3 @2xl:table-row @2xl:rounded-none @2xl:border-0 @2xl:border-b"
                        >
                          <TableCell className={`col-span-2 ${CELL} ${STICKY_START}`}>
                            <div className="flex items-center gap-2 whitespace-normal @2xl:whitespace-nowrap">
                              {swatch && (
                                <span
                                  aria-hidden="true"
                                  className="inline-block size-4 rounded-full border"
                                  style={{ backgroundColor: swatch }}
                                />
                              )}
                              <span className="font-medium">{label}</span>
                            </div>
                            {linked && (
                              <p id={hintId} className="text-xs text-muted-foreground">
                                Vinculada a UvoPOS
                                <span className="sr-only">: el SKU, el precio y el stock se cambian en el POS</span>
                              </p>
                            )}
                          </TableCell>
                          <TableCell className={`col-span-2 ${FIELD_CELL}`}>
                            <CardLabel>SKU</CardLabel>
                            <Input
                              aria-label={`SKU de ${label}`}
                              className="w-full @2xl:w-32"
                              value={draft.sku}
                              disabled={locked}
                              aria-describedby={lockReason}
                              onChange={(event) => edit(variation, { sku: event.target.value })}
                            />
                          </TableCell>
                          <TableCell className={FIELD_CELL}>
                            <CardLabel>Precio</CardLabel>
                            <Input
                              aria-label={`Precio de ${label}`}
                              type="number"
                              min="1"
                              step="1"
                              className="w-full @2xl:w-24"
                              value={draft.price}
                              disabled={locked}
                              aria-describedby={lockReason}
                              onChange={(event) => edit(variation, { price: event.target.value })}
                            />
                          </TableCell>
                          <TableCell className={FIELD_CELL}>
                            <CardLabel>Precio normal</CardLabel>
                            <Input
                              aria-label={`Precio normal de ${label}`}
                              type="number"
                              min="1"
                              step="1"
                              className="w-full @2xl:w-24"
                              value={draft.compareAtPrice}
                              onChange={(event) => edit(variation, { compareAtPrice: event.target.value })}
                            />
                          </TableCell>
                          <TableCell className={FIELD_CELL}>
                            <CardLabel>Stock</CardLabel>
                            <Input
                              aria-label={`Stock de ${label}`}
                              type="number"
                              min="0"
                              step="1"
                              className="w-full @2xl:w-20"
                              value={draft.stock}
                              disabled={locked}
                              aria-describedby={lockReason}
                              onChange={(event) => edit(variation, { stock: event.target.value })}
                            />
                          </TableCell>
                          <TableCell className={FIELD_CELL}>
                            <CardLabel>Peso (kg)</CardLabel>
                            <Input
                              aria-label={`Peso en kg de ${label}`}
                              type="number"
                              min="0"
                              step="0.01"
                              className="w-full @2xl:w-20"
                              value={draft.weight}
                              onChange={(event) => edit(variation, { weight: event.target.value })}
                            />
                          </TableCell>
                          <TableCell className={FIELD_CELL}>
                            <CardLabel>Foto</CardLabel>
                            <select
                              aria-label={`Foto de ${label}`}
                              className={`${NATIVE_SELECT} w-full @2xl:w-28`}
                              value={draft.imageId}
                              onChange={(event) => edit(variation, { imageId: event.target.value })}
                            >
                              <option value="">Sin foto</option>
                              {images.map((image, index) => (
                                <option key={image.id} value={String(image.id)}>
                                  {`Foto ${index + 1}${image.isFeatured ? ' (destacada)' : ''}`}
                                </option>
                              ))}
                            </select>
                          </TableCell>
                          <TableCell className={FIELD_CELL}>
                            <CardLabel>Activa</CardLabel>
                            <Switch
                              aria-label={`Activa: ${label}`}
                              checked={draft.active}
                              onCheckedChange={(checked) => edit(variation, { active: checked })}
                            />
                          </TableCell>
                          <TableCell className={`col-span-2 ${CELL} ${STICKY_END}`}>
                            <div className="flex justify-end gap-1">
                              <Button
                                type="button"
                                size="sm"
                                disabled={!changed || busyRow === variation.id}
                                aria-label={`Guardar ${label}`}
                                onClick={() => save(variation)}
                              >
                                Guardar
                              </Button>
                              <AlertDialog>
                                <AlertDialogTrigger asChild>
                                  <Button
                                    type="button"
                                    variant="ghost"
                                    size="icon"
                                    disabled={busyRow === variation.id}
                                    aria-label={`Eliminar ${label}`}
                                  >
                                    <Trash2 className="size-4 text-destructive" />
                                  </Button>
                                </AlertDialogTrigger>
                                <AlertDialogContent>
                                  <AlertDialogHeader>
                                    <AlertDialogTitle>¿Eliminar la variante «{label}»?</AlertDialogTitle>
                                    <AlertDialogDescription>
                                      Se elimina de forma permanente. Si ya tiene ventas no se puede eliminar: en ese
                                      caso, desactívala.
                                    </AlertDialogDescription>
                                  </AlertDialogHeader>
                                  <AlertDialogFooter>
                                    <AlertDialogCancel>Cancelar</AlertDialogCancel>
                                    <AlertDialogAction onClick={() => remove(variation)}>Eliminar</AlertDialogAction>
                                  </AlertDialogFooter>
                                </AlertDialogContent>
                              </AlertDialog>
                            </div>
                          </TableCell>
                        </TableRow>
                      )
                    })}
                  </TableBody>
                </Table>
              </div>
            </section>
          )}
        </CardContent>
      </Card>
      {variations.length > 0 && links && (
        <PosVariantLinks
          productId={productId}
          variations={rows}
          links={links}
          onLinksChange={setLinks}
          labelOf={labelOf}
          onCommand={onCommand}
        />
      )}
    </div>
  )
}
