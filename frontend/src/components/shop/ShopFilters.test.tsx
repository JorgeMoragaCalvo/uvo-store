import { describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import ActiveFilters from './ActiveFilters'
import ShopFilters from './ShopFilters'
import type { FilterEdit } from './ShopFilters'
import { readShopFilters } from '@/utils/shopFilters'
import type { FacetOption, ProductFacets } from '@/types/api'

function option(name: string, count: number, colorHex: string | null = null): FacetOption {
  return { key: name.toLowerCase().replace('ó', 'o'), name, colorHex, count }
}

const facets: ProductFacets = {
  brands: [option('Adidas', 4), option('Nike', 12)],
  attributes: [
    { key: 'color', name: 'Color', type: 'swatch', options: [option('Rojo', 2, '#ff0000'), option('Azul', 0, '#0000ff')] },
  ],
  specs: [{ key: 'material', name: 'Material', type: null, options: [option('Algodón', 3)] }],
}

function filtersAt(query: string, overrides: Partial<ProductFacets> | null = {}) {
  const onChange = vi.fn<(edit: FilterEdit) => void>()
  const element = (current: Partial<ProductFacets> | null, url = query) => (
    <ShopFilters
      id="shop-filters"
      open
      filters={readShopFilters(new URLSearchParams(url))}
      facets={current && { ...facets, ...current }}
      categories={[]}
      fieldsKey={0}
      resultsLabel="Ver 3 productos"
      onChange={onChange}
      onClear={vi.fn()}
      onShowResults={vi.fn()}
    />
  )
  const view = render(element(overrides))
  return {
    onChange,
    /** La URL que queda después del último cambio pedido. */
    url: () => {
      const params = new URLSearchParams(query)
      onChange.mock.lastCall?.[0](params)
      return decodeURIComponent(params.toString())
    },
    update: (current: Partial<ProductFacets>, url: string) => view.rerender(element(current, url)),
  }
}

// Etapa 3 por rubro. Los filtros del costado, con cuántos productos hay en cada opción.
describe('ShopFilters', () => {
  it('shows each option with its count, and hides the ones left without products', () => {
    filtersAt('')

    const brands = screen.getByRole('group', { name: 'Marca' })
    expect(within(brands).getAllByRole('checkbox').map((box) => box.closest('label')?.textContent)).toEqual([
      'Adidas (4)',
      'Nike (12)',
    ])
    expect(screen.getByRole('checkbox', { name: 'Algodón (3)' })).not.toBeChecked()
    expect(screen.queryByRole('checkbox', { name: /Azul/ })).not.toBeInTheDocument()
  })

  it('keeps a checked option even with no products, so it can be taken out', async () => {
    const user = userEvent.setup()
    const { url } = filtersAt('attr=color:azul&attr=color:rojo')

    const azul = screen.getByRole('checkbox', { name: 'Azul (0)' })
    expect(azul).toBeChecked()
    await user.click(azul)

    expect(url()).toBe('attr=color:rojo')
  })

  it('checks one option on top of the others', async () => {
    const user = userEvent.setup()
    const { url } = filtersAt('brand=nike&in_stock=true')

    await user.click(screen.getByRole('checkbox', { name: 'Adidas (4)' }))
    expect(url()).toBe('in_stock=true&brand=nike&brand=adidas')

    await user.click(screen.getByRole('checkbox', { name: 'Algodón (3)' }))
    expect(url()).toBe('brand=nike&in_stock=true&spec=material:algodon')
  })

  it('folds a long list, but shows a checked option that is further down', async () => {
    const user = userEvent.setup()
    const brands = Array.from({ length: 12 }, (_, i) => option(`Marca${i + 1}`, 1))
    filtersAt('brand=marca11', { brands })

    const group = screen.getByRole('group', { name: 'Marca' })
    expect(within(group).getAllByRole('checkbox')).toHaveLength(9)
    expect(screen.getByRole('checkbox', { name: 'Marca11 (1)' })).toBeChecked()

    const more = screen.getByRole('button', { name: 'Ver las 12 opciones de Marca' })
    expect(more).toHaveAttribute('aria-expanded', 'false')
    await user.click(more)

    expect(within(group).getAllByRole('checkbox')).toHaveLength(12)
    expect(screen.getByRole('button', { name: 'Ver menos opciones de Marca' })).toHaveFocus()
  })

  it('leaves the focus on the filters when the option that had it goes away', async () => {
    const user = userEvent.setup()
    const { update } = filtersAt('attr=color:azul')

    await user.click(screen.getByRole('checkbox', { name: 'Azul (0)' }))
    update({ attributes: [] }, '')

    expect(screen.getByRole('complementary', { name: 'Filtros' })).toHaveFocus()
  })

  it('without the counts, keeps the filters that do not need them', () => {
    filtersAt('', null)

    expect(screen.getByLabelText('Buscar')).toBeInTheDocument()
    expect(screen.getByRole('checkbox', { name: 'Solo en stock' })).toBeInTheDocument()
    expect(screen.queryByRole('group', { name: 'Marca' })).not.toBeInTheDocument()
  })

  it('does not filter again when a text field is left as it was', async () => {
    const user = userEvent.setup()
    const { onChange, url } = filtersAt('search=polera&page=2')

    await user.click(screen.getByLabelText('Buscar'))
    await user.tab()
    expect(onChange).not.toHaveBeenCalled()

    await user.type(screen.getByLabelText('Precio mínimo'), '1000')
    await user.tab()
    expect(onChange).toHaveBeenCalledTimes(1)
    expect(url()).toContain('min_price=1000')
  })
})

describe('ActiveFilters', () => {
  it('has one button per filter', async () => {
    const user = userEvent.setup()
    const onRemove = vi.fn()
    const talla = { key: 'attr:talla:m', label: 'Talla: M', remove: vi.fn() }
    render(<ActiveFilters filters={[{ key: 'brand:nike', label: 'Marca: Nike', remove: vi.fn() }, talla]} onRemove={onRemove} />)

    const list = screen.getByRole('list', { name: 'Filtros puestos' })
    expect(within(list).getAllByRole('listitem')).toHaveLength(2)
    await user.click(screen.getByRole('button', { name: 'Quitar el filtro Talla: M' }))

    expect(onRemove).toHaveBeenCalledWith(talla)
  })

  it('is not there without filters', () => {
    const { container } = render(<ActiveFilters filters={[]} onRemove={vi.fn()} />)

    expect(container).toBeEmptyDOMElement()
  })
})
