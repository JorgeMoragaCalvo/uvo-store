import { useEffect, useRef, useState } from 'react'
import { useParams, useSearchParams } from 'react-router-dom'
import { useProductsStore } from '../stores/useProductsStore'
import { useStoreSettingsStore } from '../stores/useStoreSettingsStore'
import ProductCard from '../components/ProductCard'
import Loading from '../components/Loading'
import { useStoreTitle } from '../hooks/useDocumentTitle'
import type { ProductSearchParams } from '../types/api'

const PER_PAGE = 12

const SORT_OPTIONS: { label: string; sortBy: ProductSearchParams['sort_by']; sortOrder: ProductSearchParams['sort_order'] }[] = [
  { label: 'Más recientes', sortBy: 'createdAt', sortOrder: 'desc' },
  { label: 'Precio: menor a mayor', sortBy: 'price', sortOrder: 'asc' },
  { label: 'Precio: mayor a menor', sortBy: 'price', sortOrder: 'desc' },
  { label: 'Nombre A-Z', sortBy: 'name', sortOrder: 'asc' },
]

// Also mounted at /category/:slug — the route param wins over ?category= when both are present.
export default function Shop() {
  const { slug } = useParams()
  const [searchParams, setSearchParams] = useSearchParams()
  const { products, totalPages, page, loading, error } = useProductsStore()
  const search = useProductsStore((state) => state.search)
  const categories = useStoreSettingsStore((state) => state.categories)
  const [filtersOpen, setFiltersOpen] = useState(false)
  const headingRef = useRef<HTMLHeadingElement>(null)

  const category = slug ?? searchParams.get('category') ?? ''
  const brand = searchParams.get('brand') ?? ''
  const searchTerm = searchParams.get('search') ?? ''
  const minPrice = searchParams.get('min_price') ?? ''
  const maxPrice = searchParams.get('max_price') ?? ''
  const type = (searchParams.get('type') as ProductSearchParams['type']) ?? ''
  const inStock = searchParams.get('in_stock') === 'true'
  const onSale = searchParams.get('on_sale') === 'true'
  const sortBy = (searchParams.get('sort_by') as ProductSearchParams['sort_by']) ?? 'createdAt'
  const sortOrder = (searchParams.get('sort_order') as ProductSearchParams['sort_order']) ?? 'desc'
  const currentPage = Number(searchParams.get('page') ?? '1')

  // Etapa 2 por rubro. La URL trae el slug («nike»); el nombre («Nike») viene en los productos. Se recuerda, para que no
  // cambie si otro filtro deja la lista vacía.
  const foundBrand = products.find((product) => product.brand?.slug === brand)?.brand ?? null
  const [knownBrand, setKnownBrand] = useState(foundBrand)
  if (foundBrand && foundBrand.slug !== knownBrand?.slug) setKnownBrand(foundBrand)
  const brandName = knownBrand?.slug === brand ? knownBrand.name : brand

  useEffect(() => {
    search({
      search: searchTerm || undefined,
      category: category || undefined,
      brand: brand || undefined,
      type: type || undefined,
      in_stock: inStock || undefined,
      on_sale: onSale || undefined,
      min_price: minPrice ? Number(minPrice) : undefined,
      max_price: maxPrice ? Number(maxPrice) : undefined,
      sort_by: sortBy,
      sort_order: sortOrder,
      per_page: PER_PAGE,
      page: currentPage,
    })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [category, brand, searchTerm, type, inStock, onSale, minPrice, maxPrice, sortBy, sortOrder, currentPage])

  function updateParam(key: string, value: string | null, resetPage = true) {
    const next = new URLSearchParams(searchParams)
    if (value) next.set(key, value)
    else next.delete(key)
    if (resetPage) next.delete('page')
    setSearchParams(next)
  }

  function clearFilters() {
    setSearchParams({})
  }

  function clearBrand() {
    updateParam('brand', null)
    // El botón que se pulsó desaparece con el filtro.
    headingRef.current?.focus()
  }

  const title = slug ? categories.find((c) => c.slug === slug)?.name ?? 'Categoría' : 'Todos los Productos'
  useStoreTitle(searchTerm ? `Resultados para «${searchTerm}»` : title)

  return (
    <div className="mx-auto max-w-6xl p-4 py-8">
      <h1 ref={headingRef} tabIndex={-1} className="mb-6 text-2xl font-semibold text-dark outline-none">{title}</h1>

      {/* Bajo lg los filtros van encima de los productos; abiertos por defecto empujaban el catálogo
          más de una pantalla hacia abajo en el celular. */}
      <button
        type="button"
        onClick={() => setFiltersOpen((open) => !open)}
        aria-expanded={filtersOpen}
        aria-controls="shop-filters"
        className="mb-4 rounded border border-gray-400 px-4 py-2 text-sm font-medium text-dark lg:hidden"
      >
        {filtersOpen ? 'Ocultar filtros' : 'Filtros'}
      </button>

      <div className="grid gap-6 lg:grid-cols-4">
        <aside id="shop-filters" className={`${filtersOpen ? 'block' : 'hidden'} space-y-6 lg:col-span-1 lg:block`}>
          <div>
            <label htmlFor="shop-search" className="mb-1 block text-sm font-medium text-dark">Buscar</label>
            <input
              id="shop-search"
              type="search"
              defaultValue={searchTerm}
              onBlur={(event) => updateParam('search', event.target.value || null)}
              placeholder="Buscar productos..."
              className="w-full rounded border border-gray-400 px-3 py-1.5 text-base sm:text-sm"
            />
          </div>

          {!slug && (
            <fieldset>
              <legend className="mb-2 text-sm font-medium text-dark">Categoría</legend>
              <div className="space-y-1 text-sm text-secondary">
                <label className="flex items-center gap-2">
                  <input type="radio" name="category" checked={category === ''} onChange={() => updateParam('category', null)} />
                  Todas
                </label>
                {categories.map((c) => (
                  <label key={c.id} className="flex items-center gap-2">
                    <input type="radio" name="category" checked={category === c.slug} onChange={() => updateParam('category', c.slug)} />
                    {c.name}
                  </label>
                ))}
              </div>
            </fieldset>
          )}

          <fieldset>
            <legend className="mb-2 text-sm font-medium text-dark">Precio</legend>
            <div className="flex items-center gap-2">
              <input
                type="number"
                aria-label="Precio mínimo"
                defaultValue={minPrice}
                onBlur={(event) => updateParam('min_price', event.target.value || null)}
                placeholder="Mín"
                className="w-full rounded border border-gray-400 px-2 py-1.5 text-base sm:text-sm"
              />
              <span aria-hidden="true" className="text-secondary">-</span>
              <input
                type="number"
                aria-label="Precio máximo"
                defaultValue={maxPrice}
                onBlur={(event) => updateParam('max_price', event.target.value || null)}
                placeholder="Máx"
                className="w-full rounded border border-gray-400 px-2 py-1.5 text-base sm:text-sm"
              />
            </div>
          </fieldset>

          <div>
            <label htmlFor="shop-type" className="mb-2 block text-sm font-medium text-dark">Tipo</label>
            <select
              id="shop-type"
              value={type}
              onChange={(event) => updateParam('type', event.target.value || null)}
              className="w-full rounded border border-gray-400 px-2 py-1.5 text-base sm:text-sm"
            >
              <option value="">Todos</option>
              <option value="SIMPLE">Simple</option>
              <option value="VARIABLE">Con variaciones</option>
            </select>
          </div>

          <label className="flex items-center gap-2 text-sm text-secondary">
            <input
              type="checkbox"
              checked={inStock}
              onChange={(event) => updateParam('in_stock', event.target.checked ? 'true' : null)}
            />
            Solo en stock
          </label>

          <label className="flex items-center gap-2 text-sm text-secondary">
            <input
              type="checkbox"
              checked={onSale}
              onChange={(event) => updateParam('on_sale', event.target.checked ? 'true' : null)}
            />
            En oferta
          </label>

          <button type="button" onClick={clearFilters} className="text-sm text-primary underline">
            Limpiar filtros
          </button>
        </aside>

        <div className="lg:col-span-3">
          <div className="mb-4 flex flex-wrap items-center justify-end gap-2">
            {/* Aquí y no entre los filtros, que en el celular están plegados: se llega desde la ficha, y hay que ver por
                qué no están todos los productos. */}
            {brand && (
              <p className="mr-auto flex items-center gap-1 rounded-full border border-gray-400 py-0.5 pl-3 pr-1 text-sm text-dark">
                <span>Marca: {brandName}</span>
                <button
                  type="button"
                  onClick={clearBrand}
                  aria-label={`Quitar el filtro de marca ${brandName}`}
                  className="size-7 rounded-full text-lg leading-none text-secondary hover:text-dark"
                >
                  <span aria-hidden="true">×</span>
                </button>
              </p>
            )}
            <label htmlFor="shop-sort" className="text-sm text-secondary">Ordenar por</label>
            <select
              id="shop-sort"
              value={`${sortBy}:${sortOrder}`}
              onChange={(event) => {
                const [newSortBy, newSortOrder] = event.target.value.split(':')
                const next = new URLSearchParams(searchParams)
                next.set('sort_by', newSortBy)
                next.set('sort_order', newSortOrder)
                next.delete('page')
                setSearchParams(next)
              }}
              className="rounded border border-gray-400 px-2 py-1.5 text-base sm:text-sm"
            >
              {SORT_OPTIONS.map((option) => (
                <option key={option.label} value={`${option.sortBy}:${option.sortOrder}`}>
                  {option.label}
                </option>
              ))}
            </select>
          </div>

          {loading ? (
            <Loading size="lg" label="Cargando productos…" />
          ) : error ? (
            // PROD-24b. Una falla de red decía «No se encontraron productos», como si el catálogo estuviera vacío.
            <p role="alert" className="py-12 text-center text-secondary">{error}</p>
          ) : products.length === 0 ? (
            <p className="py-12 text-center text-secondary">No se encontraron productos.</p>
          ) : (
            <div className="grid grid-cols-2 gap-4 sm:grid-cols-3">
              {products.map((product) => (
                <ProductCard key={product.id} product={product} />
              ))}
            </div>
          )}

          {totalPages > 1 && (
            <nav aria-label="Paginación" className="mt-6 flex flex-wrap justify-center gap-2">
              {Array.from({ length: totalPages }, (_, i) => i + 1).map((p) => (
                <button
                  key={p}
                  type="button"
                  onClick={() => {
                    const next = new URLSearchParams(searchParams)
                    next.set('page', String(p))
                    setSearchParams(next)
                  }}
                  aria-label={`Página ${p}`}
                  aria-current={p === page ? 'page' : undefined}
                  className={`size-9 rounded text-sm sm:size-8 ${p === page ? 'bg-primary text-white' : 'border border-gray-400 text-dark'}`}
                >
                  {p}
                </button>
              ))}
            </nav>
          )}
        </div>
      </div>
    </div>
  )
}
