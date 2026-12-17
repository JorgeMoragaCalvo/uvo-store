import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import Cart from './Cart'
import { useCartStore } from '@/stores/useCartStore'
import type { CartLine } from '@/stores/useCartStore'
import type { CartCalculationResult, Product } from '@/types/api'

const { calculationResult } = vi.hoisted(() => ({
  calculationResult: {
    subtotalWithoutTax: 10000,
    subtotalWithTax: 10000,
    shippingCost: 0,
    taxAmount: 0,
    discountAmount: 0,
    total: 10000,
    pricesIncludeTax: false,
    taxRate: 0,
    freeShippingThreshold: null,
    shippingEnabled: false,
    shippingAvailable: true,
    couponApplied: false,
    shippingOptions: [],
    shippingMethodId: null,
    pickupOnlyProductIds: [],
  } satisfies CartCalculationResult,
}))

vi.mock('@/services/api', () => ({
  default: {
    cart: {
      calculate: vi.fn().mockResolvedValue(calculationResult),
      validate: vi.fn().mockResolvedValue({ valid: true, items: [], errors: {} }),
    },
  },
}))

const product: Product = {
  id: 1,
  name: 'Producto de prueba',
  slug: 'producto-de-prueba',
  shortDescription: null,
  description: null,
  productType: 'simple',
  sku: 'SKU-1',
  price: 5000,
  compareAtPrice: null,
  formattedPrice: '$5.000',
  stock: 10,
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
  variantOptions: [],
  brand: null,
  specs: [],
  sizeGuide: null,
  weight: null,
  pickupOnly: false,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
}

const line: CartLine = { id: 1, type: 'product', product, variation: null, quantity: 2 }

function renderCart() {
  return render(
    <MemoryRouter>
      <Cart />
    </MemoryRouter>,
  )
}

describe('Cart page', () => {
  beforeEach(() => {
    localStorage.clear()
    useCartStore.setState({ lineErrors: {}, maxQuantities: {}, priceChanges: {}, totalsError: false })
  })

  it('shows an empty-cart message with a link back to the shop', () => {
    useCartStore.setState({ items: [], totals: useCartStore.getInitialState().totals })

    renderCart()

    expect(screen.getByText('Tu carrito está vacío')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /ir a la tienda/i })).toHaveAttribute('href', '/shop')
  })

  it('lists cart lines and the order summary totals', () => {
    useCartStore.setState({ items: [line], totals: { ...useCartStore.getInitialState().totals, total: 10000 } })

    renderCart()

    expect(screen.getByText(product.name)).toBeInTheDocument()
    expect(screen.getAllByText('$10.000')).toHaveLength(2) // line subtotal + order total
    expect(screen.getByRole('link', { name: /finalizar compra/i })).toHaveAttribute('href', '/checkout')
  })

  it('removing the only line brings back the empty-cart state', async () => {
    useCartStore.setState({ items: [line], totals: { ...useCartStore.getInitialState().totals, total: 10000 } })
    const user = userEvent.setup()

    renderCart()
    await user.click(screen.getByRole('button', { name: 'Eliminar Producto de prueba del carrito' }))

    expect(screen.getByText('Tu carrito está vacío')).toBeInTheDocument()
  })

  // PROD-24b. El carrito de localStorage puede tener días: al abrirlo se pregunta por cada línea.
  it('flags the line that ran out of stock', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.cart.validate).mockResolvedValueOnce({
      valid: false,
      items: [],
      errors: { 'items.0': 'Stock insuficiente. Solo queda 1 disponible' },
    })
    useCartStore.setState({ items: [line], totals: { ...useCartStore.getInitialState().totals, total: 10000 } })

    renderCart()

    expect(await screen.findByText('Stock insuficiente. Solo queda 1 disponible')).toBeInTheDocument()
    expect(screen.getByText(/un producto necesita atención/i)).toBeInTheDocument()
  })

  it('disables «+» once the line reaches the stock the store reported', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.cart.validate).mockResolvedValueOnce({
      valid: true,
      items: [{ id: 1, type: 'product', name: product.name, variation: null, price: 5000, stock: 2, image: null, maxQuantity: 2 }],
      errors: {},
    })
    useCartStore.setState({ items: [line], totals: { ...useCartStore.getInitialState().totals, total: 10000 } })

    renderCart()

    await vi.waitFor(() =>
      expect(screen.getByRole('button', { name: 'Agregar uno de Producto de prueba' })).toBeDisabled(),
    )
  })

  // Etapa 5 por rubro. Según la cotización, no según el producto guardado en el carrito.
  it('marks the lines that are only picked up in the store', () => {
    useCartStore.setState({
      items: [line],
      totals: { ...useCartStore.getInitialState().totals, pickupOnlyProductIds: [product.id] },
    })

    renderCart()

    expect(screen.getByText('Solo retiro en tienda')).toBeInTheDocument()
  })

  // GAP-07. Un carrito de hace días mostraba el precio de entonces en la línea y el de hoy en el total.
  it('shows the current price of a line and says it changed', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.cart.validate).mockResolvedValueOnce({
      valid: true,
      items: [{ id: 1, type: 'product', name: product.name, variation: null, price: 6000, stock: 10, image: null, maxQuantity: 10 }],
      errors: {},
    })
    useCartStore.setState({ items: [line], totals: { ...useCartStore.getInitialState().totals, total: 12000 } })

    renderCart()

    expect(await screen.findByText('Cambió de precio: antes $5.000, ahora $6.000 por unidad')).toBeInTheDocument()
    expect(screen.getAllByText('$12.000')).toHaveLength(2) // line subtotal at the new price + order total
  })
})
