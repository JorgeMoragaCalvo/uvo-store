import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { CartCalculationResult, Product, ProductVariation } from '@/types/api'

vi.mock('@/services/api', () => ({
  default: {
    cart: {
      calculate: vi.fn(),
      validate: vi.fn(),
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
  price: 1000,
  compareAtPrice: null,
  formattedPrice: '$1.000',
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

const calculationResult: CartCalculationResult = {
  subtotalWithoutTax: 1000,
  subtotalWithTax: 1190,
  shippingCost: 0,
  taxAmount: 190,
  discountAmount: 0,
  total: 1190,
  pricesIncludeTax: false,
  taxRate: 19,
  freeShippingThreshold: null,
  shippingEnabled: false,
  shippingAvailable: true,
  couponApplied: false,
  shippingOptions: [],
  shippingMethodId: null,
  pickupOnlyProductIds: [],
}

describe('useCartStore', () => {
  beforeEach(async () => {
    localStorage.clear()
    vi.clearAllMocks()
    const api = (await import('@/services/api')).default
    vi.mocked(api.cart.calculate).mockResolvedValue(calculationResult)
    const { useCartStore } = await import('./useCartStore')
    useCartStore.setState({ items: [], totals: useCartStore.getInitialState().totals, priceChanges: {} })
  })

  it('adds a new product to an empty cart', async () => {
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product)

    expect(useCartStore.getState().items).toHaveLength(1)
    expect(useCartStore.getState().items[0]).toMatchObject({ id: 1, type: 'product', quantity: 1 })
  })

  it('increments the quantity when the same product is added again', async () => {
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product)
    useCartStore.getState().addItem(product, 2)

    expect(useCartStore.getState().items).toHaveLength(1)
    expect(useCartStore.getState().items[0].quantity).toBe(3)
  })

  it('ensureItem creates the line when the product is not in the cart yet', async () => {
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().ensureItem(product, 2)

    expect(useCartStore.getState().items).toHaveLength(1)
    expect(useCartStore.getState().items[0]).toMatchObject({ id: 1, type: 'product', quantity: 2 })
  })

  // "Comprar Ahora" must neither add nor subtract. Both directions have been shipped as bugs:
  // adding doubled the product, and setting it to the selector's value reduced a cart the customer
  // had built by pressing "Agregar al Carrito" more than once.
  it('ensureItem leaves an existing line exactly as it was', async () => {
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product)
    useCartStore.getState().addItem(product)
    useCartStore.getState().ensureItem(product, 1)

    expect(useCartStore.getState().items).toHaveLength(1)
    expect(useCartStore.getState().items[0].quantity).toBe(2)
  })

  it('ensureItem does not recalculate totals when there is nothing to change', async () => {
    const api = (await import('@/services/api')).default
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product)
    await vi.waitFor(() => expect(api.cart.calculate).toHaveBeenCalled())
    vi.mocked(api.cart.calculate).mockClear()

    useCartStore.getState().ensureItem(product, 1)

    expect(api.cart.calculate).not.toHaveBeenCalled()
  })

  it('ensureItem keeps a variation as its own line', async () => {
    const { useCartStore } = await import('./useCartStore')
    const variation = { id: 99, stock: 5, inStock: true } as unknown as ProductVariation

    useCartStore.getState().addItem(product, 1)
    useCartStore.getState().ensureItem(product, 3, variation)

    const items = useCartStore.getState().items
    expect(items).toHaveLength(2)
    expect(items.find((i) => i.type === 'product')?.quantity).toBe(1)
    expect(items.find((i) => i.type === 'variation')?.quantity).toBe(3)
  })

  it('addItem does not mutate the line objects of the previous state', async () => {
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product, 1)
    const before = useCartStore.getState().items[0]

    useCartStore.getState().addItem(product, 2)

    expect(before.quantity).toBe(1)
    expect(useCartStore.getState().items[0].quantity).toBe(3)
  })

  it('updates the quantity of an existing line', async () => {
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product)
    useCartStore.getState().updateQuantity(product.id, 'product', 5)

    expect(useCartStore.getState().items[0].quantity).toBe(5)
  })

  it('removes a line from the cart', async () => {
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product)
    useCartStore.getState().removeItem(product.id, 'product')

    expect(useCartStore.getState().items).toHaveLength(0)
  })

  it('clears the cart and resets totals', async () => {
    const { useCartStore, selectItemCount } = await import('./useCartStore')
    useCartStore.getState().addItem(product, 3)
    useCartStore.getState().clearCart()

    expect(useCartStore.getState().items).toHaveLength(0)
    expect(selectItemCount(useCartStore.getState())).toBe(0)
  })

  it('persists items to localStorage on every mutation', async () => {
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product, 2)

    const stored = JSON.parse(localStorage.getItem('uvostore_cart') ?? '[]')
    expect(stored).toHaveLength(1)
    expect(stored[0].quantity).toBe(2)
  })

  it('recalculates totals from the API after adding an item', async () => {
    const api = (await import('@/services/api')).default
    const { useCartStore } = await import('./useCartStore')

    useCartStore.getState().addItem(product)
    await vi.waitFor(() => expect(api.cart.calculate).toHaveBeenCalled())

    expect(useCartStore.getState().totals.total).toBe(1190)
  })

  // GAP-07. El carrito guardado no sabe si el precio cambió; /cart/validate sí.
  it('keeps the price the backend confirmed, without a notice when it is the one shown', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.cart.validate).mockResolvedValue({
      valid: true,
      items: [{ id: 1, type: 'product', name: product.name, variation: null, price: 1000, stock: 10, image: null, maxQuantity: 10 }],
      errors: {},
    })
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product)

    await useCartStore.getState().validateCart()

    expect(useCartStore.getState().items[0].unitPrice).toBe(1000)
    expect(useCartStore.getState().priceChanges).toEqual({})
  })

  it('flags a line whose price changed since the customer saw it, and saves the new one', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.cart.validate).mockResolvedValue({
      valid: true,
      items: [{ id: 1, type: 'product', name: product.name, variation: null, price: 1200, stock: 10, image: null, maxQuantity: 10 }],
      errors: {},
    })
    const { useCartStore } = await import('./useCartStore')
    useCartStore.getState().addItem(product)

    await useCartStore.getState().validateCart()

    expect(useCartStore.getState().priceChanges).toEqual({ 'product:1': { from: 1000, to: 1200 } })
    expect(useCartStore.getState().items[0].unitPrice).toBe(1200)
    expect(JSON.parse(localStorage.getItem('uvostore_cart') ?? '[]')[0].unitPrice).toBe(1200)
  })

  // Etapa 5 por rubro.
  describe('la forma de recibir el pedido', () => {
    const option = { description: null, deliveryTime: null, deliveryDates: null }
    const despacho = { ...option, methodId: 1, name: 'Despacho', pickup: false, cost: 3990 }
    const retiro = { ...option, methodId: 2, name: 'Retiro', pickup: true, cost: 0 }

    beforeEach(async () => {
      const { useCartStore } = await import('./useCartStore')
      useCartStore.setState({ shippingMethodId: null, deliveryDate: null })
    })

    // V47.
    it('el día elegido sigue mientras la forma aplicada lo ofrezca, y se olvida al cambiar de forma', async () => {
      const api = (await import('@/services/api')).default
      const { useCartStore } = await import('./useCartStore')
      const conDias = { ...despacho, deliveryDates: ['2027-02-13', '2027-02-15'] }
      vi.mocked(api.cart.calculate).mockResolvedValue({
        ...calculationResult,
        shippingOptions: [conDias, retiro],
        shippingMethodId: 1,
      })
      useCartStore.getState().addItem(product)
      useCartStore.getState().setDeliveryDate('2027-02-15')

      await useCartStore.getState().calculateTotals()
      expect(useCartStore.getState().deliveryDate).toBe('2027-02-15')

      // Pasó la hora de corte, o el comerciante cerró ese día: ya no está en la lista.
      vi.mocked(api.cart.calculate).mockResolvedValue({
        ...calculationResult,
        shippingOptions: [{ ...conDias, deliveryDates: ['2027-02-13'] }, retiro],
        shippingMethodId: 1,
      })
      await useCartStore.getState().calculateTotals()
      expect(useCartStore.getState().deliveryDate).toBeNull()

      useCartStore.getState().setDeliveryDate('2027-02-13')
      await useCartStore.getState().setShippingMethod(2)
      expect(useCartStore.getState().deliveryDate).toBeNull()
    })

    it('cotiza con la elegida, y no manda ninguna mientras el comprador no elija', async () => {
      const api = (await import('@/services/api')).default
      const { useCartStore } = await import('./useCartStore')
      useCartStore.getState().addItem(product)
      expect(vi.mocked(api.cart.calculate).mock.lastCall?.[4]).toBeUndefined()

      vi.mocked(api.cart.calculate).mockResolvedValue({
        ...calculationResult,
        shippingOptions: [despacho, retiro],
        shippingMethodId: 2,
      })
      await useCartStore.getState().setShippingMethod(2)

      expect(vi.mocked(api.cart.calculate).mock.lastCall?.[4]).toBe(2)
      expect(useCartStore.getState().shippingMethodId).toBe(2)
      expect(useCartStore.getState().totals.shippingMethodId).toBe(2)
    })

    it('olvida la elegida cuando ya no se ofrece', async () => {
      const api = (await import('@/services/api')).default
      const { useCartStore } = await import('./useCartStore')
      useCartStore.setState({ shippingMethodId: 2 })
      vi.mocked(api.cart.calculate).mockResolvedValue({
        ...calculationResult,
        shippingOptions: [despacho],
        shippingMethodId: 1,
      })
      useCartStore.getState().addItem(product)

      await vi.waitFor(() => expect(useCartStore.getState().totals.shippingMethodId).toBe(1))
      expect(useCartStore.getState().shippingMethodId).toBeNull()
    })

    // Con dos clics seguidos, la respuesta del primero puede llegar después de la del segundo.
    it('ignora una respuesta atrasada', async () => {
      const api = (await import('@/services/api')).default
      const { useCartStore } = await import('./useCartStore')
      useCartStore.getState().addItem(product)
      const answers: Record<number, (value: CartCalculationResult) => void> = {}
      vi.mocked(api.cart.calculate).mockImplementation(
        (_items, _region, _commune, _coupon, requested) =>
          new Promise((resolve) => {
            answers[requested as number] = resolve
          }),
      )
      const first = useCartStore.getState().setShippingMethod(2)
      const second = useCartStore.getState().setShippingMethod(1)
      answers[1]({ ...calculationResult, shippingOptions: [despacho, retiro], shippingMethodId: 1, shippingCost: 3990 })
      answers[2]({ ...calculationResult, shippingOptions: [despacho, retiro], shippingMethodId: 2, shippingCost: 0 })
      await Promise.all([first, second])

      expect(useCartStore.getState().shippingMethodId).toBe(1)
      expect(useCartStore.getState().totals.shippingCost).toBe(3990)
    })

    it('un carrito vaciado no se vuelve a llenar con una cotización en vuelo', async () => {
      const api = (await import('@/services/api')).default
      const { useCartStore } = await import('./useCartStore')
      useCartStore.getState().addItem(product)
      let answer: (value: CartCalculationResult) => void = () => {}
      vi.mocked(api.cart.calculate).mockImplementation(
        () =>
          new Promise((resolve) => {
            answer = resolve
          }),
      )
      const pending = useCartStore.getState().setShippingMethod(2)
      useCartStore.getState().clearCart()
      answer({ ...calculationResult, shippingMethodId: 2 })
      await pending

      expect(useCartStore.getState().totals.total).toBe(0)
      expect(useCartStore.getState().shippingMethodId).toBeNull()
    })
  })

  it('selectItemCount sums quantities across all lines', async () => {
    const { useCartStore, selectItemCount } = await import('./useCartStore')
    useCartStore.getState().addItem(product, 2)
    useCartStore.setState((state) => ({
      items: [...state.items, { id: 2, type: 'product', product: { ...product, id: 2 }, variation: null, quantity: 4 }],
    }))

    expect(selectItemCount(useCartStore.getState())).toBe(6)
  })
})
