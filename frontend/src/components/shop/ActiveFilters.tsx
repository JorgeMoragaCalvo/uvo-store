import type { ActiveFilter } from '../../utils/shopFilters'

/**
 * Etapa 3 por rubro. Los filtros puestos, sobre los productos y no entre los filtros, que en el celular están plegados:
 * se llega desde un enlace, y hay que ver por qué no están todos los productos. Cada uno se quita por separado.
 */
export default function ActiveFilters({
  filters,
  onRemove,
}: {
  filters: ActiveFilter[]
  onRemove: (filter: ActiveFilter) => void
}) {
  if (filters.length === 0) return null

  return (
    <ul aria-label="Filtros puestos" className="mb-4 flex flex-wrap gap-2">
      {filters.map((filter) => (
        <li
          key={filter.key}
          className="flex max-w-full items-center gap-1 rounded-full border border-gray-400 py-0.5 pl-3 pr-1 text-sm text-dark"
        >
          <span className="truncate">{filter.label}</span>
          <button
            type="button"
            onClick={() => onRemove(filter)}
            aria-label={`Quitar el filtro ${filter.label}`}
            className="size-7 shrink-0 rounded-full text-lg leading-none text-secondary hover:text-dark"
          >
            <span aria-hidden="true">×</span>
          </button>
        </li>
      ))}
    </ul>
  )
}
