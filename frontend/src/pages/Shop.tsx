import { useEffect, useRef, useState } from 'react'
import { flushSync } from 'react-dom'
import { useParams, useSearchParams } from 'react-router-dom'
import { useProductsStore } from '../stores/useProductsStore'
import { useStoreSettingsStore } from '../stores/useStoreSettingsStore'
import ActiveFilters from '../components/shop/ActiveFilters'
import ShopFilters from '../components/shop/ShopFilters'
import type { FilterEdit } from '../components/shop/ShopFilters'
import ProductCard from '../components/ProductCard'
import Loading from '../components/Loading'
import { useStoreTitle } from '../hooks/useDocumentTitle'
import { useFacets } from '../hooks/useFacets'
import { activeFilters, productCount, readShopFilters, toFilterParams } from '../utils/shopFilters'
import type { ActiveFilter } from '../utils/shopFilters'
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
  const { products, totalElements, totalPages, page, loading, error } = useProductsStore()
  const search = useProductsStore((state) => state.search)
  const categories = useStoreSettingsStore((state) => state.categories)
  const [filtersOpen, setFiltersOpen] = useState(false)
  const [fieldsKey, setFieldsKey] = useState(0)
  const headingRef = useRef<HTMLHeadingElement>(null)
  const resultsRef = useRef<HTMLDivElement>(null)

  const filters = readShopFilters(searchParams, slug)
  const filterParams = toFilterParams(filters)
  const sortBy = (searchParams.get('sort_by') as ProductSearchParams['sort_by']) ?? 'createdAt'
  const sortOrder = (searchParams.get('sort_order') as ProductSearchParams['sort_order']) ?? 'desc'
  const currentPage = Number(searchParams.get('page') ?? '1')

  useEffect(() => {
    search({ ...filterParams, sort_by: sortBy, sort_order: sortOrder, per_page: PER_PAGE, page: currentPage })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [JSON.stringify(filterParams), sortBy, sortOrder, currentPage])

  const facets = useFacets(filterParams)
  const active = activeFilters(filters, { facets, categories, products, categoryIsPage: slug !== undefined })

  // El router aplica un cambio de la URL un instante después. Dos seguidos (salir de «Buscar» marcando una casilla) parten
  // del último pedido y no del que todavía está en pantalla: si no, el segundo borraba el primero.
  const latestParams = useRef(searchParams)
  useEffect(() => {
    latestParams.current = searchParams
  }, [searchParams])

  function changeParams(edit: FilterEdit, resetPage = true) {
    const next = new URLSearchParams(latestParams.current)
    edit(next)
    if (resetPage) next.delete('page')
    latestParams.current = next
    setSearchParams(next)
  }

  function clearFilters() {
    latestParams.current = new URLSearchParams()
    setSearchParams({})
    setFieldsKey((key) => key + 1)
  }

  function removeFilter(filter: ActiveFilter) {
    changeParams(filter.remove)
    // El botón que se pulsó desaparece con el filtro.
    headingRef.current?.focus()
  }

  function showResults() {
    // Plegar los filtros antes de mover la página: están encima, y al irse cambian dónde quedan los productos.
    flushSync(() => setFiltersOpen(false))
    resultsRef.current?.focus({ preventScroll: true })
    resultsRef.current?.scrollIntoView?.({ block: 'start' })
  }

  const title = slug ? categories.find((c) => c.slug === slug)?.name ?? 'Categoría' : 'Todos los Productos'
  useStoreTitle(filters.search ? `Resultados para «${filters.search}»` : title)
  const counted = !loading && !error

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
        {filtersOpen ? 'Ocultar filtros' : active.length > 0 ? `Filtros (${active.length})` : 'Filtros'}
      </button>

      <div className="grid gap-6 lg:grid-cols-4">
        <ShopFilters
          id="shop-filters"
          open={filtersOpen}
          filters={filters}
          facets={facets}
          categories={slug ? null : categories}
          fieldsKey={fieldsKey}
          resultsLabel={counted ? `Ver ${productCount(totalElements)}` : 'Ver productos'}
          onChange={changeParams}
          onClear={clearFilters}
          onShowResults={showResults}
        />

        {/* El margen de scroll deja los resultados bajo el encabezado, que es fijo. */}
        <div ref={resultsRef} tabIndex={-1} className="min-w-0 scroll-mt-32 outline-none lg:col-span-3">
          <ActiveFilters filters={active} onRemove={removeFilter} />

          <div className="mb-4 flex flex-wrap items-center justify-end gap-2">
            {/* Vacío mientras carga, y siempre en la página: así el lector de pantalla anuncia cada resultado nuevo. */}
            <p role="status" className="mr-auto text-sm text-secondary">
              {counted ? productCount(totalElements) : ''}
            </p>
            <label htmlFor="shop-sort" className="text-sm text-secondary">Ordenar por</label>
            <select
              id="shop-sort"
              value={`${sortBy}:${sortOrder}`}
              onChange={(event) => {
                const [newSortBy, newSortOrder] = event.target.value.split(':')
                changeParams((params) => {
                  params.set('sort_by', newSortBy)
                  params.set('sort_order', newSortOrder)
                })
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
                  onClick={() => changeParams((params) => params.set('page', String(p)), false)}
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
