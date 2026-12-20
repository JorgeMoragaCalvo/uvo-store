import { useEffect, useRef, useState } from 'react'
import type { Category, FacetOption, ProductFacets } from '../../types/api'
import { setParam, toggleOption } from '../../utils/shopFilters'
import type { OptionParam, ShopFilters as Filters } from '../../utils/shopFilters'

/** Cuántas opciones se ven antes de «Ver las N». */
const COLLAPSED_OPTIONS = 8

/** Cambia los parámetros de la URL que recibe. */
export type FilterEdit = (params: URLSearchParams) => void

/**
 * Etapa 3 por rubro. Las opciones de un filtro, con cuántos productos hay en cada una. Las que quedaron en 0 no se
 * muestran, salvo las marcadas, que hay que poder quitar. El orden es siempre el del servidor: marcar una no mueve las
 * demás.
 */
function FacetGroup({
  name,
  options,
  isSelected,
  onToggle,
}: {
  name: string
  options: FacetOption[]
  isSelected: (option: FacetOption) => boolean
  onToggle: (option: FacetOption) => void
}) {
  const [expanded, setExpanded] = useState(false)
  const available = options.filter((option) => option.count > 0 || isSelected(option))
  if (available.length === 0) return null

  const collapsible = available.length > COLLAPSED_OPTIONS
  // Plegada, una marcada que está más abajo se ve igual.
  const visible =
    collapsible && !expanded ? available.filter((option, i) => i < COLLAPSED_OPTIONS || isSelected(option)) : available

  return (
    <fieldset className="min-w-0">
      <legend className="mb-1 text-sm font-medium text-dark">{name}</legend>
      <div className="text-sm text-secondary">
        {visible.map((option) => (
          <label key={option.key} className="flex items-center gap-2 py-1">
            <input
              type="checkbox"
              className="shrink-0"
              checked={isSelected(option)}
              onChange={() => onToggle(option)}
            />
            {option.colorHex && (
              <span
                aria-hidden="true"
                className="size-4 shrink-0 rounded-full border border-gray-400"
                style={{ backgroundColor: option.colorHex }}
              />
            )}
            <span className="min-w-0 break-words">
              {option.name} ({option.count.toLocaleString('es-CL')})
            </span>
          </label>
        ))}
      </div>
      {collapsible && (
        <button
          type="button"
          aria-expanded={expanded}
          onClick={() => setExpanded((open) => !open)}
          className="mt-1 py-1 text-sm text-primary underline"
        >
          {expanded ? 'Ver menos' : `Ver las ${available.length}`}{' '}
          <span className="sr-only">opciones de {name}</span>
        </button>
      )}
    </fieldset>
  )
}

/** Los filtros del costado. En el celular van sobre los productos, plegados hasta que se piden. */
export default function ShopFilters({
  id,
  open,
  filters,
  facets,
  categories,
  fieldsKey,
  resultsLabel,
  onChange,
  onClear,
  onShowResults,
}: {
  id: string
  open: boolean
  filters: Filters
  facets: ProductFacets | null
  /** `null` en la página de una categoría, donde no se elige otra. */
  categories: Category[] | null
  /** Cambia cuando hay que vaciar los campos de texto, aunque lo escrito no haya llegado a la URL. */
  fieldsKey: number
  resultsLabel: string
  onChange: (edit: FilterEdit) => void
  onClear: () => void
  onShowResults: () => void
}) {
  const container = useRef<HTMLElement>(null)
  const lastFocused = useRef<HTMLElement | null>(null)

  // Al desmarcar una opción en 0, la opción se va, y con ella el foco: se deja en los filtros y no al comienzo de la página.
  useEffect(() => {
    if (lastFocused.current?.isConnected === false && document.activeElement === document.body) {
      lastFocused.current = null
      container.current?.focus({ preventScroll: true })
    }
  }, [facets])

  function commit(name: string, current: string, value: string) {
    // Salir del campo sin haberlo cambiado no es filtrar: volvía a la página 1.
    if (value !== current) onChange((params) => setParam(params, name, value || null))
  }

  function group(param: OptionParam, key: string, name: string, options: FacetOption[]) {
    const value = (option: FacetOption) => (param === 'brand' ? option.key : `${key}:${option.key}`)
    return (
      <FacetGroup
        key={`${param}:${key}`}
        name={name}
        options={options}
        isSelected={(option) => filters[param].includes(value(option))}
        onToggle={(option) => onChange((params) => toggleOption(params, param, value(option)))}
      />
    )
  }

  return (
    <aside
      id={id}
      ref={container}
      tabIndex={-1}
      aria-label="Filtros"
      onFocus={(event) => {
        lastFocused.current = event.target
      }}
      className={`${open ? 'block' : 'hidden'} space-y-6 outline-none lg:col-span-1 lg:block`}
    >
      <div>
        <label htmlFor="shop-search" className="mb-1 block text-sm font-medium text-dark">Buscar</label>
        <input
          key={`${fieldsKey}:${filters.search}`}
          id="shop-search"
          type="search"
          defaultValue={filters.search}
          onBlur={(event) => commit('search', filters.search, event.target.value.trim())}
          placeholder="Buscar productos..."
          className="w-full rounded border border-gray-400 px-3 py-1.5 text-base sm:text-sm"
        />
      </div>

      {categories && (
        <fieldset>
          <legend className="mb-2 text-sm font-medium text-dark">Categoría</legend>
          <div className="space-y-1 text-sm text-secondary">
            <label className="flex items-center gap-2">
              <input
                type="radio"
                name="category"
                checked={filters.category === ''}
                onChange={() => onChange((params) => setParam(params, 'category', null))}
              />
              Todas
            </label>
            {categories.map((category) => (
              <label key={category.id} className="flex items-center gap-2">
                <input
                  type="radio"
                  name="category"
                  checked={filters.category === category.slug}
                  onChange={() => onChange((params) => setParam(params, 'category', category.slug))}
                />
                {category.name}
              </label>
            ))}
          </div>
        </fieldset>
      )}

      <fieldset>
        <legend className="mb-2 text-sm font-medium text-dark">Precio</legend>
        <div className="flex items-center gap-2">
          <input
            key={`${fieldsKey}:min:${filters.minPrice}`}
            type="number"
            aria-label="Precio mínimo"
            defaultValue={filters.minPrice}
            onBlur={(event) => commit('min_price', filters.minPrice, event.target.value)}
            placeholder="Mín"
            className="w-full rounded border border-gray-400 px-2 py-1.5 text-base sm:text-sm"
          />
          <span aria-hidden="true" className="text-secondary">-</span>
          <input
            key={`${fieldsKey}:max:${filters.maxPrice}`}
            type="number"
            aria-label="Precio máximo"
            defaultValue={filters.maxPrice}
            onBlur={(event) => commit('max_price', filters.maxPrice, event.target.value)}
            placeholder="Máx"
            className="w-full rounded border border-gray-400 px-2 py-1.5 text-base sm:text-sm"
          />
        </div>
      </fieldset>

      {/* Antes que los filtros con conteos, que llegan después: no se mueven cuando aparecen. */}
      <div className="text-sm text-secondary">
        <label className="flex items-center gap-2 py-1">
          <input
            type="checkbox"
            checked={filters.inStock}
            onChange={(event) => onChange((params) => setParam(params, 'in_stock', event.target.checked ? 'true' : null))}
          />
          Solo en stock
        </label>
        <label className="flex items-center gap-2 py-1">
          <input
            type="checkbox"
            checked={filters.onSale}
            onChange={(event) => onChange((params) => setParam(params, 'on_sale', event.target.checked ? 'true' : null))}
          />
          En oferta
        </label>
      </div>

      {facets && group('brand', 'brand', 'Marca', facets.brands)}
      {facets?.attributes.map((attribute) => group('attr', attribute.key, attribute.name, attribute.options))}
      {facets?.specs.map((spec) => group('spec', spec.key, spec.name, spec.options))}

      <button type="button" onClick={onClear} className="text-sm text-primary underline">
        Limpiar filtros
      </button>

      <button
        type="button"
        onClick={onShowResults}
        className="block w-full rounded bg-primary px-4 py-2.5 text-sm font-medium text-white lg:hidden"
      >
        {resultsLabel}
      </button>
    </aside>
  )
}
