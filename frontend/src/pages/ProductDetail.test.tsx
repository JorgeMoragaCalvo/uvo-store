import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import ProductDetail from './ProductDetail'
import { useCartStore } from '@/stores/useCartStore'
import type { Product, ProductVariation } from '@/types/api'

const navigateMock = vi.fn()

vi.mock('react-router-dom', async (importOriginal) => {
  const actual = await importOriginal<typeof import('react-router-dom')>()
  return { ...actual, useNavigate: () => navigateMock }
})

vi.mock('@/services/api', () => ({
  default: {
    products: {
      getBySlug: vi.fn(),
      getRelated: vi.fn(),
    },
    cart: {
      calculate: vi.fn().mockResolvedValue({
        subtotalWithoutTax: 0,
        subtotalWithTax: 0,
        shippingCost: 0,
        taxAmount: 0,
        discountAmount: 0,
        total: 0,
        pricesIncludeTax: false,
        taxRate: 0,
        freeShippingThreshold: null,
        shippingEnabled: false,
      }),
    },
  },
}))

const simpleProduct: Product = {
  id: 1,
  name: 'Producto simple',
  slug: 'producto-simple',
  shortDescription: null,
  description: 'Descripción larga',
  productType: 'simple',
  sku: 'SKU-1',
  price: 5000,
  compareAtPrice: null,
  formattedPrice: '$5.000',
  stock: 3,
  inStock: true,
  manageStock: true,
  featuredImage: null,
  images: [],
  active: true,
  featured: false,
  metaTitle: null,
  metaDescription: null,
  category: null,
  variations: [],
  variationsCount: null,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
}

const variation: ProductVariation = {
  id: 10,
  productId: 2,
  sku: 'SKU-2-ROJO',
  price: 6000,
  compareAtPrice: null,
  formattedPrice: '$6.000',
  stock: 5,
  inStock: true,
  weight: null,
  image: null,
  active: true,
  attributes: { Color: 'Rojo' },
  attributeIds: { Color: 1 },
  createdAt: '2026-01-01T00:00:00Z',
}

const variableProduct: Product = {
  ...simpleProduct,
  id: 2,
  slug: 'producto-variable',
  name: 'Producto variable',
  productType: 'variable',
  variations: [variation],
}

function renderAt(slug: string) {
  return render(
    <MemoryRouter initialEntries={[`/product/${slug}`]}>
      <Routes>
        <Route path="/product/:slug" element={<ProductDetail />} />
      </Routes>
    </MemoryRouter>,
  )
}

describe('ProductDetail page', () => {
  beforeEach(() => {
    localStorage.clear()
    navigateMock.mockClear()
    useCartStore.setState({ items: [], totals: useCartStore.getInitialState().totals })
  })

  it('shows a not-found message when the product fails to load', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockRejectedValue({ status: 404, message: 'Product not found' })
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    renderAt('no-existe')

    expect(await screen.findByRole('heading', { name: 'Producto no encontrado.' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /ver otros productos/i })).toHaveAttribute('href', '/shop')
  })

  // PROD-24b. Una red caída decía «Producto no encontrado», como si se hubiera borrado.
  it('does not call a network failure «not found»', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockRejectedValue({ message: 'Network Error' })
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    renderAt('producto-simple')

    expect(await screen.findByRole('alert')).toHaveTextContent(/no pudimos conectar/i)
    expect(screen.queryByText('Producto no encontrado.')).not.toBeInTheDocument()
  })

  it('adds a simple product to the cart with the selected quantity', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(simpleProduct)
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    const user = userEvent.setup()
    renderAt(simpleProduct.slug)

    await screen.findByText(simpleProduct.name)
    await user.click(screen.getByRole('button', { name: 'Aumentar cantidad' }))
    await user.click(screen.getByRole('button', { name: /agregar al carrito/i }))

    expect(useCartStore.getState().items).toHaveLength(1)
    expect(useCartStore.getState().items[0].quantity).toBe(2)
  })

  it('navigates to checkout after "Comprar Ahora"', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(simpleProduct)
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    const user = userEvent.setup()
    renderAt(simpleProduct.slug)

    await screen.findByText(simpleProduct.name)
    await user.click(screen.getByRole('button', { name: /comprar ahora/i }))

    expect(useCartStore.getState().items).toHaveLength(1)
    // The quantity assertion this test was missing — checking only the line count is what let the
    // duplication bug below through.
    expect(useCartStore.getState().items[0].quantity).toBe(1)
    expect(navigateMock).toHaveBeenCalledWith('/checkout')
  })

  it('does not duplicate the product when adding it and then pressing "Comprar Ahora"', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(simpleProduct)
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    const user = userEvent.setup()
    renderAt(simpleProduct.slug)

    await screen.findByText(simpleProduct.name)
    await user.click(screen.getByRole('button', { name: /agregar al carrito/i }))
    await user.click(screen.getByRole('button', { name: /comprar ahora/i }))

    expect(useCartStore.getState().items).toHaveLength(1)
    expect(useCartStore.getState().items[0].quantity).toBe(1)
    expect(navigateMock).toHaveBeenCalledWith('/checkout')
  })

  // The regression this replaced the first fix over: the cart said 2, the selector still said 1, and
  // "Comprar Ahora" took it down to 1 — it must not subtract any more than it may add.
  it('"Comprar Ahora" does not reduce a cart built by pressing "Agregar" twice', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(simpleProduct)
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    const user = userEvent.setup()
    renderAt(simpleProduct.slug)

    await screen.findByText(simpleProduct.name)
    const addButton = screen.getByRole('button', { name: /agregar al carrito/i })
    await user.click(addButton)
    await user.click(addButton)
    await user.click(screen.getByRole('button', { name: /comprar ahora/i }))

    expect(useCartStore.getState().items).toHaveLength(1)
    expect(useCartStore.getState().items[0].quantity).toBe(2)
    expect(navigateMock).toHaveBeenCalledWith('/checkout')
  })

  it('"Comprar Ahora" leaves alone whatever is already in the cart', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(simpleProduct)
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    const user = userEvent.setup()
    renderAt(simpleProduct.slug)

    await screen.findByText(simpleProduct.name)
    await user.click(screen.getByRole('button', { name: 'Aumentar cantidad' }))
    await user.click(screen.getByRole('button', { name: /agregar al carrito/i }))
    await user.click(screen.getByRole('button', { name: /comprar ahora/i }))

    // 2: neither doubled to 4 nor reduced.
    expect(useCartStore.getState().items[0].quantity).toBe(2)
  })

  it('pressing "Agregar al Carrito" repeatedly still accumulates', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(simpleProduct)
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    const user = userEvent.setup()
    renderAt(simpleProduct.slug)

    await screen.findByText(simpleProduct.name)
    const addButton = screen.getByRole('button', { name: /agregar al carrito/i })
    await user.click(addButton)
    await user.click(addButton)
    await user.click(addButton)

    expect(useCartStore.getState().items[0].quantity).toBe(3)
  })

  it('requires selecting a matching attribute before a variable product can be added', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(variableProduct)
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    const user = userEvent.setup()
    renderAt(variableProduct.slug)

    await screen.findByText(variableProduct.name)
    const addButton = screen.getByRole('button', { name: /agregar al carrito/i })
    expect(addButton).toBeDisabled()

    await user.click(screen.getByRole('button', { name: 'Rojo' }))
    await waitFor(() => expect(addButton).toBeEnabled())

    await user.click(addButton)
    expect(useCartStore.getState().items[0].variation?.id).toBe(variation.id)
  })
})
