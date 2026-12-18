import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import Shop from './Shop'
import api from '@/services/api'
import { useProductsStore } from '@/stores/useProductsStore'
import { useStoreSettingsStore } from '@/stores/useStoreSettingsStore'
import type { Product, ProductFacets } from '@/types/api'

vi.mock('@/services/api', () => ({ default: { products: { getFacets: vi.fn() } } }))

const search = vi.fn()

const zapatilla = {
  id: 1,
  name: 'Zapatilla',
  slug: 'zapatilla',
  productType: 'simple',
  formattedPrice: '$39.990',
  inStock: true,
  images: [],
  category: null,
  brand: { id: 5, name: 'Nike', slug: 'nike' },
} as unknown as Product

const facets: ProductFacets = {
  brands: [
    { key: 'adidas', name: 'Adidas', colorHex: null, count: 4 },
    { key: 'nike', name: 'Nike', colorHex: null, count: 12 },
  ],
  attributes: [
    { key: 'talla', name: 'Talla', type: 'button', options: [{ key: 'm', name: 'M', colorHex: null, count: 2 }] },
  ],
  specs: [],
}

function Location() {
  return <output data-testid="url">{useLocation().search}</output>
}

function renderAt(url: string) {
  return render(
    <MemoryRouter initialEntries={[url]}>
      <Routes>
        <Route path="/shop" element={<Shop />} />
        <Route path="/category/:slug" element={<Shop />} />
      </Routes>
      <Location />
    </MemoryRouter>,
  )
}

function url() {
  return decodeURIComponent(screen.getByTestId('url').textContent ?? '')
}

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.products.getFacets).mockResolvedValue(facets)
  useStoreSettingsStore.setState(useStoreSettingsStore.getInitialState())
  useProductsStore.setState({ products: [zapatilla], totalElements: 1, totalPages: 1, page: 1, loading: false, error: null, search })
})

/**
 * Bajo lg los filtros van encima de los productos. Cerrados por defecto: abiertos empujaban el catálogo
 * más de una pantalla hacia abajo en el celular. En escritorio la clase lg:block los muestra siempre
 * (jsdom no aplica media queries, así que aquí se afirma solo el estado del botón y la clase base).
 */
describe('Shop filters on small screens', () => {
  it('starts with the filters collapsed', async () => {
    renderAt('/shop')

    expect(await screen.findByRole('button', { name: 'Filtros' })).toHaveAttribute('aria-expanded', 'false')
    expect(document.getElementById('shop-filters')).toHaveClass('hidden', 'lg:block')
  })

  it('shows and hides the filters with the button', async () => {
    const user = userEvent.setup()
    renderAt('/shop')

    await user.click(screen.getByRole('button', { name: 'Filtros' }))
    expect(screen.getByRole('button', { name: 'Ocultar filtros' })).toHaveAttribute('aria-expanded', 'true')
    expect(document.getElementById('shop-filters')).not.toHaveClass('hidden')

    await user.click(screen.getByRole('button', { name: 'Ocultar filtros' }))
    expect(document.getElementById('shop-filters')).toHaveClass('hidden')
  })

  it('says how many filters are on, and goes to the results with «Ver N productos»', async () => {
    const user = userEvent.setup()
    useProductsStore.setState({ totalElements: 14 })
    renderAt('/shop?brand=nike&attr=talla:m')

    await user.click(await screen.findByRole('button', { name: 'Filtros (2)' }))
    await user.click(screen.getByRole('button', { name: 'Ver 14 productos' }))

    expect(document.getElementById('shop-filters')).toHaveClass('hidden')
    expect(screen.getByRole('link', { name: 'Zapatilla' }).closest('[tabindex="-1"]')).toHaveFocus()
  })
})

// Etapa 3 por rubro. Varias opciones por filtro, con sus conteos, y una etiqueta por cada una.
describe('Shop filters', () => {
  it('asks for the products and their counts with the same filters', async () => {
    renderAt('/shop?brand=nike&brand=adidas&attr=talla:m&in_stock=true&page=2')

    expect(search).toHaveBeenCalledWith(
      expect.objectContaining({ brand: ['nike', 'adidas'], attr: ['talla:m'], in_stock: true, page: 2 }),
    )
    expect(api.products.getFacets).toHaveBeenCalledWith({ brand: ['nike', 'adidas'], attr: ['talla:m'], in_stock: true })
    expect(await screen.findByText('Marca: Adidas')).toBeInTheDocument()
    expect(screen.getByText('Marca: Nike')).toBeInTheDocument()
    expect(screen.getByText('Talla: M')).toBeInTheDocument()
  })

  it('adds an option with its checkbox and goes back to the first page', async () => {
    const user = userEvent.setup()
    renderAt('/shop?brand=nike&page=2')

    await user.click(await screen.findByRole('checkbox', { name: 'Adidas (4)' }))

    expect(url()).toBe('?brand=nike&brand=adidas')
    expect(search).toHaveBeenLastCalledWith(expect.objectContaining({ brand: ['nike', 'adidas'], page: 1 }))
    expect(screen.getByRole('checkbox', { name: 'Adidas (4)' })).toBeChecked()
  })

  it('removes only one with its tag, and leaves the focus on the title', async () => {
    const user = userEvent.setup()
    renderAt('/shop?brand=nike&in_stock=true&page=2')

    await user.click(await screen.findByRole('button', { name: 'Quitar el filtro Marca: Nike' }))

    expect(url()).toBe('?in_stock=true')
    expect(search).toHaveBeenLastCalledWith(expect.objectContaining({ brand: undefined, in_stock: true, page: 1 }))
    expect(screen.queryByText(/^Marca:/)).not.toBeInTheDocument()
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus()
  })

  it('keeps both changes when one follows the other before the page updates', async () => {
    renderAt('/shop')
    const adidas = await screen.findByRole('checkbox', { name: 'Adidas (4)' })

    // Salir de «Buscar» haciendo clic en una casilla son dos cambios, uno detrás del otro.
    act(() => {
      fireEvent.blur(screen.getByLabelText('Buscar'), { target: { value: 'polera' } })
      fireEvent.click(adidas)
    })

    await waitFor(() => expect(url()).toBe('?search=polera&brand=adidas'))
  })

  it('«Limpiar filtros» also empties the text fields, even one not applied yet', async () => {
    const user = userEvent.setup()
    renderAt('/shop?brand=nike&search=zapa&min_price=1000')
    await user.type(screen.getByLabelText('Precio máximo'), '5000')

    act(() => {
      fireEvent.blur(screen.getByLabelText('Precio máximo'))
      fireEvent.click(screen.getByRole('button', { name: 'Limpiar filtros' }))
    })

    await waitFor(() => expect(url()).toBe(''))
    expect(screen.getByLabelText('Buscar')).toHaveValue('')
    expect(screen.getByLabelText('Precio mínimo')).toHaveValue(null)
    expect(screen.getByLabelText('Precio máximo')).toHaveValue(null)
  })

  it('updates the search field when the header searches something else', async () => {
    const user = userEvent.setup()
    renderAt('/shop?search=zapa')
    expect(screen.getByLabelText('Buscar')).toHaveValue('zapa')

    await user.click(screen.getByRole('button', { name: 'Quitar el filtro Búsqueda: zapa' }))

    expect(screen.getByLabelText('Buscar')).toHaveValue('')
  })

  it('announces how many products there are, and nothing while it loads', () => {
    useProductsStore.setState({ totalElements: 1, loading: true })
    renderAt('/shop')
    const count = screen.getAllByRole('status').find((status) => status.tagName === 'P')
    expect(count).toBeEmptyDOMElement()

    act(() => useProductsStore.setState({ loading: false }))

    expect(count).toHaveTextContent('1 producto')
  })

  it('still shows the products and the tags when the counts fail', async () => {
    vi.mocked(api.products.getFacets).mockRejectedValue({ status: 500 })
    renderAt('/shop?brand=nike')

    await waitFor(() => expect(api.products.getFacets).toHaveBeenCalled())
    expect(screen.getByRole('link', { name: 'Zapatilla' })).toBeInTheDocument()
    expect(screen.getByText('Marca: Nike')).toBeInTheDocument()
    expect(screen.queryByRole('group', { name: 'Marca' })).not.toBeInTheDocument()
  })

  it('in a category page filters within it, without offering other categories', async () => {
    const user = userEvent.setup()
    renderAt('/category/ropa')

    await user.click(await screen.findByRole('checkbox', { name: 'Nike (12)' }))

    expect(search).toHaveBeenLastCalledWith(expect.objectContaining({ category: 'ropa', brand: ['nike'] }))
    expect(screen.queryByRole('group', { name: 'Categoría' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Filtros (1)' })).toBeInTheDocument()
  })

  it('no longer offers the product type', async () => {
    renderAt('/shop?type=VARIABLE')

    expect(await screen.findByRole('group', { name: 'Talla' })).toBeInTheDocument()
    expect(screen.queryByLabelText('Tipo')).not.toBeInTheDocument()
    expect(search.mock.lastCall?.[0]).not.toHaveProperty('type')
  })
})
