import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, useLocation } from 'react-router-dom'
import Shop from './Shop'
import { useProductsStore } from '@/stores/useProductsStore'
import { useStoreSettingsStore } from '@/stores/useStoreSettingsStore'
import type { Product } from '@/types/api'

/**
 * Bajo lg los filtros van encima de los productos. Cerrados por defecto: abiertos empujaban el catálogo
 * más de una pantalla hacia abajo en el celular. En escritorio la clase lg:block los muestra siempre
 * (jsdom no aplica media queries, así que aquí se afirma solo el estado del botón y la clase base).
 */
function renderShop() {
  return render(
    <MemoryRouter initialEntries={['/shop']}>
      <Shop />
    </MemoryRouter>,
  )
}

describe('Shop filters', () => {
  beforeEach(() => {
    useStoreSettingsStore.setState(useStoreSettingsStore.getInitialState())
    useProductsStore.setState({ products: [], totalPages: 0, page: 1, loading: false, search: vi.fn() })
  })

  it('starts with the filters collapsed on small screens', () => {
    renderShop()

    expect(screen.getByRole('button', { name: 'Filtros' })).toHaveAttribute('aria-expanded', 'false')
    expect(document.getElementById('shop-filters')).toHaveClass('hidden', 'lg:block')
  })

  it('shows and hides the filters with the button', async () => {
    const user = userEvent.setup()
    renderShop()

    await user.click(screen.getByRole('button', { name: 'Filtros' }))
    expect(screen.getByRole('button', { name: 'Ocultar filtros' })).toHaveAttribute('aria-expanded', 'true')
    expect(document.getElementById('shop-filters')).not.toHaveClass('hidden')

    await user.click(screen.getByRole('button', { name: 'Ocultar filtros' }))
    expect(document.getElementById('shop-filters')).toHaveClass('hidden')
  })
})

// Etapa 2 por rubro. `/shop?brand=nike`, adonde lleva la marca de la ficha.
describe('Shop by brand', () => {
  const search = vi.fn()

  function Location() {
    return <output data-testid="url">{useLocation().search}</output>
  }

  function renderAt(url: string) {
    return render(
      <MemoryRouter initialEntries={[url]}>
        <Shop />
        <Location />
      </MemoryRouter>,
    )
  }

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

  beforeEach(() => {
    search.mockClear()
    useStoreSettingsStore.setState(useStoreSettingsStore.getInitialState())
    useProductsStore.setState({ products: [zapatilla], totalPages: 1, page: 1, loading: false, search })
  })

  it('asks for that brand along with the other filters, and says which one', () => {
    renderAt('/shop?brand=nike&in_stock=true')

    expect(search).toHaveBeenCalledWith(expect.objectContaining({ brand: 'nike', in_stock: true }))
    expect(screen.getByText('Marca: Nike')).toBeInTheDocument()
  })

  it('removes only the brand with its button, and leaves the focus on the title', async () => {
    const user = userEvent.setup()
    renderAt('/shop?brand=nike&in_stock=true&page=2')

    await user.click(screen.getByRole('button', { name: 'Quitar el filtro de marca Nike' }))

    expect(screen.getByTestId('url')).toHaveTextContent('?in_stock=true')
    expect(search).toHaveBeenLastCalledWith(expect.objectContaining({ brand: undefined, in_stock: true, page: 1 }))
    expect(screen.queryByText(/^Marca:/)).not.toBeInTheDocument()
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus()
  })

  it('keeps the name when another filter leaves the list empty', () => {
    renderAt('/shop?brand=nike')

    act(() => useProductsStore.setState({ products: [] }))

    expect(screen.getByText('Marca: Nike')).toBeInTheDocument()
  })

  it('is cleared by «Limpiar filtros» too', async () => {
    const user = userEvent.setup()
    renderAt('/shop?brand=nike&search=zapa')

    await user.click(screen.getByRole('button', { name: 'Limpiar filtros' }))

    expect(screen.getByTestId('url')).toBeEmptyDOMElement()
  })

  it('shows no brand without the filter', () => {
    renderAt('/shop')

    expect(search).toHaveBeenCalledWith(expect.objectContaining({ brand: undefined }))
    expect(screen.queryByText(/^Marca:/)).not.toBeInTheDocument()
  })
})
