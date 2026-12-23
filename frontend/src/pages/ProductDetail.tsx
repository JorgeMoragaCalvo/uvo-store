import { useEffect, useMemo, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import api from '../services/api'
import { useCartStore } from '../stores/useCartStore'
import { useNotificationStore } from '../stores/useNotificationStore'
import ProductCard from '../components/ProductCard'
import SizeGuide from '../components/SizeGuide'
import Loading from '../components/Loading'
import { useStoreTitle } from '../hooks/useDocumentTitle'
import { formatCurrency } from '../utils/currency'
import { availability, availabilityLabel } from '../utils/stock'
import type { Availability } from '../utils/stock'
import { friendlyError } from '../services/errors'
import type { ApiFailure } from '../services/errors'
import type { Product, ProductSpec, ProductVariation, VariantOption } from '../types/api'

/** Lo elegido: slug del atributo → id del valor (la clave de `ProductVariation.attributeIds`). */
type Selection = Record<string, number>

/** available: se puede elegir. soldOut: existe, pero sin stock. unavailable: no hay variante con lo ya elegido. */
type ValueState = 'available' | 'soldOut' | 'unavailable'

function matchesSelection(variation: ProductVariation, selection: Selection): boolean {
  return Object.entries(selection).every(([slug, valueId]) => variation.attributeIds?.[slug] === valueId)
}

// Etapa 1 por rubro. En cascada: un valor se mira con lo elegido en los atributos ANTERIORES (Color antes que
// Talla, el orden de `variantOptions`). Mirarlo con todo lo elegido dejaba al comprador sin salida: con Rojo / M
// elegido, Azul salía tachado aunque existiera Azul / S, y no había cómo cambiar de color.
function valueState(
  options: VariantOption[],
  optionIndex: number,
  valueId: number,
  selection: Selection,
  variations: ProductVariation[],
): ValueState {
  const constraint: Selection = { [options[optionIndex].slug]: valueId }
  for (const option of options.slice(0, optionIndex)) {
    if (selection[option.slug] != null) constraint[option.slug] = selection[option.slug]
  }
  const candidates = variations.filter((variation) => matchesSelection(variation, constraint))
  if (candidates.length === 0) return 'unavailable'
  return candidates.some((variation) => variation.inStock) ? 'available' : 'soldOut'
}

/** Lo elegido en los atributos posteriores a `fromIndex` que ya no combina se borra. */
function pruneSelection(
  options: VariantOption[],
  fromIndex: number,
  selection: Selection,
  variations: ProductVariation[],
): Selection {
  const next = { ...selection }
  options.forEach((option, index) => {
    if (index <= fromIndex || next[option.slug] == null) return
    if (valueState(options, index, next[option.slug], next, variations) !== 'available') delete next[option.slug]
  })
  return next
}

/** Etapa 2 por rubro. Los valores de un mismo nombre van juntos, donde apareció el primero. */
function groupSpecs(specs: ProductSpec[]): { name: string; values: string[] }[] {
  const groups = new Map<string, { name: string; values: string[] }>()
  for (const { name, value } of specs) {
    const key = name.toLowerCase()
    const group = groups.get(key)
    if (group) group.values.push(value)
    else groups.set(key, { name, values: [value] })
  }
  return [...groups.values()]
}

export default function ProductDetail() {
  const { slug } = useParams()
  const navigate = useNavigate()
  const addItem = useCartStore((state) => state.addItem)
  const ensureItem = useCartStore((state) => state.ensureItem)
  const notify = useNotificationStore((state) => state.notify)

  const [product, setProduct] = useState<Product | null>(null)
  const [related, setRelated] = useState<Product[]>([])
  const [loading, setLoading] = useState(true)
  const [notFound, setNotFound] = useState(false)
  const [loadError, setLoadError] = useState<string | null>(null)
  const [activeImage, setActiveImage] = useState<string | null>(null)
  const [selected, setSelected] = useState<Selection>({})
  const [quantity, setQuantity] = useState(1)
  useStoreTitle(notFound ? 'Producto no encontrado' : product?.name)

  useEffect(() => {
    if (!slug) return
    let cancelled = false

    async function loadProduct() {
      setLoading(true)
      setNotFound(false)
      setLoadError(null)
      setSelected({})
      setQuantity(1)

      try {
        const data = await api.products.getBySlug(slug!)
        if (cancelled) return
        setProduct(data)
        setActiveImage(data.featuredImage ?? data.images[0]?.url ?? null)
      } catch (error) {
        if (cancelled) return
        // PROD-24b. Solo un 404 es «no existe»: una red caída o un 500 decían lo mismo, y el comprador
        // creía que el producto se había borrado.
        if ((error as ApiFailure).status === 404) setNotFound(true)
        else setLoadError(friendlyError(error, 'No pudimos cargar este producto. Inténtalo de nuevo en unos minutos.'))
      } finally {
        if (!cancelled) setLoading(false)
      }
    }

    async function loadRelated() {
      try {
        const related = await api.products.getRelated(slug!)
        if (!cancelled) setRelated(related)
      } catch {
        if (!cancelled) setRelated([])
      }
    }

    loadProduct()
    loadRelated()
    return () => {
      cancelled = true
    }
  }, [slug])

  const isVariable = product?.productType === 'variable'
  // Etapa 1 por rubro. Los grupos y su orden vienen del servidor (`variantOptions`, solo con las variantes activas),
  // y una variante inactiva no se puede elegir aunque venga en `variations`.
  const options = useMemo(() => (isVariable ? product?.variantOptions ?? [] : []), [product, isVariable])
  const activeVariations = useMemo(() => (product ? product.variations.filter((v) => v.active) : []), [product])
  const allAttributesSelected = options.length > 0 && options.every((option) => selected[option.slug] != null)
  const selectedVariation = useMemo(
    () =>
      allAttributesSelected
        ? activeVariations.find((variation) =>
            options.every((option) => variation.attributeIds?.[option.slug] === selected[option.slug]),
          ) ?? null
        : null,
    [allAttributesSelected, activeVariations, options, selected],
  )

  const displayPrice = selectedVariation?.formattedPrice ?? product?.formattedPrice
  // El precio tachado de la variante elegida o, en un simple, el habitual mientras rige la oferta. Solo si es mayor:
  // un «precio anterior» igual o menor no es una rebaja.
  const shownPrice = isVariable ? selectedVariation?.price ?? null : product?.price ?? null
  const compareCandidate = isVariable ? selectedVariation?.compareAtPrice ?? null : product?.compareAtPrice ?? null
  const compareAtPrice =
    compareCandidate != null && shownPrice != null && compareCandidate > shownPrice ? compareCandidate : null
  // Lo que se le dice al comprador: «333 disponibles», «¡Últimas 3 unidades!» o «Agotado» (utils/stock). Un variable
  // sin elegir no da cifra: su stock es la suma de todas las variantes, y «12 disponibles» engañaba si la talla que
  // busca tiene una.
  let shownAvailability: Availability | null = null
  if (product) {
    if (selectedVariation) shownAvailability = availability(selectedVariation.stock, true)
    else if (isVariable) shownAvailability = product.inStock ? { kind: 'available' } : { kind: 'out' }
    else shownAvailability = availability(product.stock, product.manageStock)
  }
  // El tope del selector: el stock, o 999 sin gestión de stock, el mismo que pone el carrito (CartServiceImpl).
  const maxQuantity = selectedVariation
    ? selectedVariation.stock
    : product && !isVariable && !product.manageStock
      ? 999
      : product?.stock ?? 0
  // Al cambiar a una variante con menos unidades, la cantidad elegida baja sola hasta el nuevo tope.
  const shownQuantity = maxQuantity > 0 ? Math.min(quantity, maxQuantity) : quantity
  // Un simple agotado se podía agregar: solo los variables miraban el stock, y el rechazo llegaba en el checkout.
  const canAddToCart =
    product &&
    shownAvailability?.kind !== 'out' &&
    (!isVariable || (allAttributesSelected && selectedVariation && selectedVariation.inStock))

  function applySelection(next: Selection) {
    setSelected(next)
    // La foto cambia en cuanto lo elegido apunta a una sola: elegir Rojo ya muestra la polera roja, sin la talla.
    const images = new Set(
      activeVariations
        .filter((variation) => matchesSelection(variation, next))
        .map((variation) => variation.image)
        .filter((image): image is string => Boolean(image)),
    )
    if (images.size === 1) setActiveImage([...images][0])
  }

  function handleSelect(optionIndex: number, valueId: number) {
    const next = { ...selected, [options[optionIndex].slug]: valueId }
    applySelection(pruneSelection(options, optionIndex, next, activeVariations))
  }

  function handleClear(optionIndex: number) {
    const next = { ...selected }
    delete next[options[optionIndex].slug]
    applySelection(pruneSelection(options, optionIndex, next, activeVariations))
  }

  function handleAddToCart() {
    if (!product || !canAddToCart) return
    addItem(product, shownQuantity, selectedVariation)
    notify(`${product.name} agregado al carrito`, 'success')
  }

  function handleBuyNow() {
    if (!product || !canAddToCart) return
    // Neither adds nor replaces: if the product is already in the cart it's left alone, and only the
    // navigation happens. Adding here used to leave two units after "Agregar al Carrito"; setting it
    // to the selector's value instead used to REDUCE a cart built by pressing "Agregar" twice, since
    // the selector stays at 1.
    ensureItem(product, shownQuantity, selectedVariation)
    navigate('/checkout')
  }

  if (loading) {
    return <Loading size="lg" />
  }

  if (loadError) {
    return (
      <div className="mx-auto max-w-lg p-8 text-center">
        <h1 className="mb-2 text-xl font-semibold text-dark">No pudimos cargar el producto</h1>
        <p role="alert" className="mb-6 text-secondary">{loadError}</p>
        <Link to="/shop" className="text-primary underline">Volver a la tienda</Link>
      </div>
    )
  }

  if (notFound || !product) {
    return (
      <div className="mx-auto max-w-lg p-8 text-center">
        <h1 className="mb-2 text-xl font-semibold text-dark">Producto no encontrado.</h1>
        <p className="mb-6 text-secondary">Puede que ya no esté a la venta.</p>
        <Link to="/shop" className="text-primary underline">Ver otros productos</Link>
      </div>
    )
  }

  const shownSku = isVariable ? selectedVariation?.sku : product.sku
  const gallery = product.images.length > 0 ? product.images.map((image) => image.url) : product.featuredImage ? [product.featuredImage] : []

  return (
    <div className="mx-auto max-w-5xl p-4 py-8">
      <div className="grid gap-8 md:grid-cols-2">
        <div>
          <div className="aspect-square overflow-hidden rounded-lg bg-gray-100">
            {activeImage && <img src={activeImage} alt={product.name} loading="eager" className="h-full w-full object-cover" />}
          </div>
          {gallery.length > 1 && (
            <div className="mt-3 flex flex-wrap gap-2">
              {gallery.map((url, index) => (
                <button
                  key={url}
                  type="button"
                  onClick={() => setActiveImage(url)}
                  aria-label={`Ver imagen ${index + 1} de ${gallery.length}`}
                  aria-pressed={activeImage === url}
                  className={`h-16 w-16 shrink-0 overflow-hidden rounded border ${activeImage === url ? 'border-primary' : 'border-gray-400'}`}
                >
                  <img src={url} alt="" loading="lazy" className="h-full w-full object-cover" />
                </button>
              ))}
            </div>
          )}
        </div>

        <div>
          {product.category && <p className="mb-1 text-sm text-secondary">{product.category.name}</p>}
          {product.brand && (
            <p className="mb-1 text-sm">
              <Link
                to={`/shop?brand=${encodeURIComponent(product.brand.slug)}`}
                // inline-block: el área que se pulsa es una sola, de 24 px de alto.
                className="inline-block py-0.5 font-medium text-primary underline"
              >
                <span className="sr-only">Marca:</span> {product.brand.name}
              </Link>
            </p>
          )}
          <h1 className="mb-2 text-2xl font-semibold text-dark">{product.name}</h1>

          <div className="mb-3 flex items-center gap-2">
            <span className="text-xl font-bold text-dark">{displayPrice}</span>
            {compareAtPrice != null && (
              <span className="text-sm text-secondary line-through">
                <span className="sr-only">Precio anterior: </span>
                {formatCurrency(compareAtPrice)}
              </span>
            )}
          </div>

          {product.shortDescription && <p className="mb-4 text-sm text-secondary">{product.shortDescription}</p>}

          {/* Antes de las opciones: se mira para elegir la talla, no después. */}
          {product.sizeGuide && <SizeGuide guide={product.sizeGuide} />}

          {options.map((option, optionIndex) => {
            const chosen = option.values.find((value) => value.id === selected[option.slug])
            if (option.type === 'select') {
              const selectId = `option-${option.slug}`
              return (
                <div key={option.id} className="mb-4">
                  <label htmlFor={selectId} className="mb-1.5 block text-sm font-medium text-dark">
                    {option.name}
                  </label>
                  <select
                    id={selectId}
                    value={selected[option.slug] ?? ''}
                    onChange={(event) =>
                      event.target.value ? handleSelect(optionIndex, Number(event.target.value)) : handleClear(optionIndex)
                    }
                    className="w-full max-w-xs rounded border border-gray-400 bg-white px-3 py-2 text-sm text-dark"
                  >
                    <option value="">Elige una opción</option>
                    {option.values.map((value) => {
                      const state = valueState(options, optionIndex, value.id, selected, activeVariations)
                      return (
                        <option key={value.id} value={value.id} disabled={state !== 'available'}>
                          {value.value}
                          {state === 'soldOut' ? ' (agotado)' : state === 'unavailable' ? ' (no disponible)' : ''}
                        </option>
                      )
                    })}
                  </select>
                </div>
              )
            }
            const headingId = `option-${option.slug}`
            return (
              <div key={option.id} className="mb-4">
                <h2 id={headingId} className="mb-1.5 text-sm font-medium text-dark">
                  {option.name}
                  {chosen && <span className="font-normal text-secondary">: {chosen.value}</span>}
                </h2>
                <div className="flex flex-wrap gap-2" role="group" aria-labelledby={headingId}>
                  {option.values.map((value) => {
                    const state = valueState(options, optionIndex, value.id, selected, activeVariations)
                    const blocked = state !== 'available'
                    const reason = state === 'soldOut' ? 'agotado' : 'no disponible'
                    const pressed = selected[option.slug] === value.id
                    // aria-disabled y no disabled: el valor sigue en el orden del teclado y el lector dice por qué no.
                    const onClick = () => {
                      if (!blocked) handleSelect(optionIndex, value.id)
                    }
                    if (option.type === 'swatch' && value.colorHex) {
                      return (
                        <button
                          key={value.id}
                          type="button"
                          onClick={onClick}
                          title={`${option.name}: ${value.value}`}
                          aria-label={blocked ? `${value.value} (${reason})` : value.value}
                          aria-pressed={pressed}
                          aria-disabled={blocked || undefined}
                          className={`relative size-9 overflow-hidden rounded-full border border-gray-400 ${
                            pressed ? 'ring-2 ring-primary ring-offset-2' : ''
                          } ${blocked ? 'cursor-not-allowed opacity-40' : ''}`}
                          style={{ backgroundColor: value.colorHex }}
                        >
                          {blocked && (
                            <span
                              aria-hidden="true"
                              className="absolute left-1/2 top-1/2 h-0.5 w-12 -translate-x-1/2 -translate-y-1/2 -rotate-45 bg-gray-800"
                            />
                          )}
                        </button>
                      )
                    }
                    return (
                      <button
                        key={value.id}
                        type="button"
                        onClick={onClick}
                        // El nombre visible sigue al principio («S (agotado)»): quien dicta por voz lo encuentra igual.
                        aria-label={blocked ? `${value.value} (${reason})` : undefined}
                        aria-pressed={pressed}
                        aria-disabled={blocked || undefined}
                        className={`rounded border px-3 py-1.5 text-sm ${
                          pressed
                            ? 'border-primary bg-primary text-white'
                            : blocked
                              ? 'cursor-not-allowed border-dashed border-gray-300 text-gray-500 line-through'
                              : 'border-gray-300 text-dark'
                        }`}
                      >
                        {value.value}
                      </button>
                    )
                  })}
                </div>
              </div>
            )
          })}

          <div role="status">
            {isVariable && allAttributesSelected && !selectedVariation && (
              <p className="mb-4 text-sm text-red-700">Esa combinación no está disponible.</p>
            )}
          </div>

          <div className="mb-4 flex items-center gap-3">
            <span id="quantity-label" className="text-sm text-dark">Cantidad</span>
            <div className="flex items-center gap-2" role="group" aria-labelledby="quantity-label">
              <button
                type="button"
                onClick={() => setQuantity(Math.max(1, shownQuantity - 1))}
                disabled={shownQuantity <= 1}
                aria-label="Disminuir cantidad"
                className="size-9 rounded border border-gray-400 disabled:opacity-40 sm:size-8"
              >
                −
              </button>
              <span className="w-8 text-center" aria-live="polite">{shownQuantity}</span>
              <button
                type="button"
                onClick={() => setQuantity(Math.min(maxQuantity, shownQuantity + 1))}
                // Con stock 0 el tope dejaba de limitar y se podía pedir cualquier cantidad.
                disabled={shownQuantity >= maxQuantity}
                aria-label="Aumentar cantidad"
                className="size-9 rounded border border-gray-400 disabled:opacity-40 sm:size-8"
              >
                +
              </button>
            </div>
            {shownAvailability && (
              <span
                aria-live="polite"
                className={`text-xs ${shownAvailability.kind === 'available' ? 'text-secondary' : 'font-medium text-red-700'}`}
              >
                {availabilityLabel(shownAvailability)}
              </span>
            )}
          </div>

          {product.pickupOnly && (
            <p className="mb-4 rounded bg-amber-50 p-3 text-sm text-amber-800">
              <strong>Solo retiro en tienda.</strong> Este producto no se despacha: si lo llevas, todo tu pedido se retira.
            </p>
          )}

          <div className="flex gap-3">
            <button
              type="button"
              disabled={!canAddToCart}
              onClick={handleAddToCart}
              className="flex-1 rounded bg-primary px-4 py-2.5 text-sm font-medium text-white disabled:opacity-40"
            >
              Agregar al Carrito
            </button>
            <button
              type="button"
              disabled={!canAddToCart}
              onClick={handleBuyNow}
              className="flex-1 rounded border border-primary px-4 py-2.5 text-sm font-medium text-primary disabled:opacity-40"
            >
              Comprar Ahora
            </button>
          </div>

          {/* En un producto con variantes, el SKU de la elegida: el del padre es interno y no identifica nada. */}
          {shownSku && <p className="mt-4 text-xs text-secondary">SKU: {shownSku}</p>}
        </div>
      </div>

      {product.description && (
        <div className="mt-10 border-t border-gray-100 pt-6">
          <h2 className="mb-2 text-lg font-semibold text-dark">Descripción</h2>
          <p className="whitespace-pre-line text-sm text-secondary">{product.description}</p>
        </div>
      )}

      {product.specs.length > 0 && (
        <div className="mt-10 border-t border-gray-100 pt-6">
          <h2 className="mb-2 text-lg font-semibold text-dark">Características</h2>
          <dl className="divide-y divide-gray-100 text-sm">
            {groupSpecs(product.specs).map(({ name, values }) => (
              <div key={name} className="grid gap-x-6 gap-y-1 py-2 sm:grid-cols-[12rem_minmax(0,1fr)]">
                <dt className="break-words font-medium text-dark">{name}</dt>
                {values.map((value) => (
                  <dd key={value} className="whitespace-pre-line break-words text-secondary sm:col-start-2">
                    {value}
                  </dd>
                ))}
              </div>
            ))}
          </dl>
        </div>
      )}

      {related.length > 0 && (
        <div className="mt-10 border-t border-gray-100 pt-6">
          <h2 className="mb-4 text-lg font-semibold text-dark">Productos Relacionados</h2>
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
            {related.map((item) => (
              <ProductCard key={item.id} product={item} />
            ))}
          </div>
        </div>
      )}
    </div>
  )
}
