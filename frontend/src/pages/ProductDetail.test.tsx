import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import ProductDetail from './ProductDetail'
import { useCartStore } from '@/stores/useCartStore'
import type { Product, ProductVariation, VariantOption } from '@/types/api'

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
  variantOptions: [],
  brand: null,
  specs: [],
  sizeGuide: null,
  weight: null,
  pickupOnly: false,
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
  attributeIds: { color: 1 },
  createdAt: '2026-01-01T00:00:00Z',
}

// Lo que arma el servidor con las variantes activas: los grupos y su orden.
const colorButtons: VariantOption = {
  id: 1,
  name: 'Color',
  slug: 'color',
  type: 'button',
  values: [
    { id: 1, value: 'Rojo', slug: 'rojo', colorHex: null, sortOrder: 1 },
    { id: 2, value: 'Azul', slug: 'azul', colorHex: null, sortOrder: 2 },
  ],
}

const variableProduct: Product = {
  ...simpleProduct,
  id: 2,
  slug: 'producto-variable',
  name: 'Producto variable',
  productType: 'variable',
  variations: [variation],
  variantOptions: [{ ...colorButtons, values: [colorButtons.values[0]] }],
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

  // Etapa 5 por rubro.
  it('opens the size guide of the product, with the image and the instructions', async () => {
    const api = (await import('@/services/api')).default
    const image = 'http://demo.localhost/uploads/size-guides/a.png'
    vi.mocked(api.products.getBySlug).mockResolvedValue({ ...variableProduct, sizeGuide: { image, text: 'Elige la mayor.' } })
    vi.mocked(api.products.getRelated).mockResolvedValue([])
    const user = userEvent.setup()
    renderAt('producto-variable')

    const trigger = await screen.findByRole('button', { name: 'Guía de tallas' })
    // La imagen no se descarga hasta abrirla.
    expect(screen.queryByRole('img', { name: 'Tabla de medidas por talla' })).not.toBeInTheDocument()
    await user.click(trigger)

    const dialog = await screen.findByRole('dialog', { name: 'Guía de tallas' })
    expect(within(dialog).getByRole('img', { name: 'Tabla de medidas por talla' })).toHaveAttribute('src', image)
    expect(within(dialog).getByText('Elige la mayor.')).toBeInTheDocument()
    expect(within(dialog).getByRole('link', { name: /abrir la imagen completa/i })).toHaveAttribute('href', image)

    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(trigger).toHaveFocus()
  })

  it('shows no size guide button when the category has none', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(variableProduct)
    vi.mocked(api.products.getRelated).mockResolvedValue([])
    renderAt('producto-variable')

    expect(await screen.findByRole('heading', { name: 'Producto variable' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Guía de tallas' })).not.toBeInTheDocument()
  })

  // Etapa 2 por rubro.
  it('links the brand to its products and lists the specs, with the values of a name together', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue({
      ...simpleProduct,
      brand: { id: 5, name: 'Nike', slug: 'nike' },
      specs: [
        { name: 'Tipo de piel', value: 'Seca' },
        { name: 'Origen', value: 'Chile' },
        { name: 'tipo de piel', value: 'Mixta' },
      ],
    })
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    renderAt(simpleProduct.slug)

    expect(await screen.findByRole('link', { name: 'Marca: Nike' })).toHaveAttribute('href', '/shop?brand=nike')
    expect(screen.getByRole('heading', { name: 'Características' })).toBeInTheDocument()
    expect(screen.getAllByRole('term').map((term) => term.textContent)).toEqual(['Tipo de piel', 'Origen'])
    expect(screen.getAllByRole('definition').map((value) => value.textContent)).toEqual(['Seca', 'Mixta', 'Chile'])
  })

  it('shows neither without data', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(simpleProduct)
    vi.mocked(api.products.getRelated).mockResolvedValue([])

    renderAt(simpleProduct.slug)

    await screen.findByText(simpleProduct.name)
    expect(screen.queryByRole('link', { name: /marca/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Características' })).not.toBeInTheDocument()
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

/**
 * La disponibilidad se dice siempre; la cifra, solo con pocas unidades (utils/stock.ts). Y un agotado no se compra:
 * antes, en un simple, los botones seguían activos y el rechazo llegaba recién en el checkout.
 */
describe('ProductDetail: disponibilidad', () => {
  beforeEach(() => {
    localStorage.clear()
    useCartStore.setState({ items: [], totals: useCartStore.getInitialState().totals })
  })

  async function show(product: Product) {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(product)
    vi.mocked(api.products.getRelated).mockResolvedValue([])
    renderAt(product.slug)
    await screen.findByRole('heading', { name: product.name })
  }

  function shownQuantity() {
    return within(screen.getByRole('group', { name: 'Cantidad' })).getByText(/^\d+$/).textContent
  }

  it('con pocas unidades dice cuántas quedan', async () => {
    await show({ ...simpleProduct, stock: 3 })

    expect(screen.getByText('¡Últimas 3 unidades!')).toBeInTheDocument()
  })

  it('con una sola unidad lo dice en singular', async () => {
    await show({ ...simpleProduct, stock: 1 })

    expect(screen.getByText('¡Última unidad!')).toBeInTheDocument()
  })

  it('con stock de sobra dice cuántas hay', async () => {
    await show({ ...simpleProduct, stock: 20 })

    expect(screen.getByText('20 disponibles')).toBeInTheDocument()
    expect(screen.queryByText('Disponible')).not.toBeInTheDocument()
  })

  it('un simple agotado dice «Agotado» y no se puede comprar', async () => {
    await show({ ...simpleProduct, stock: 0, inStock: false })

    expect(screen.getByText('Agotado')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /agregar al carrito/i })).toBeDisabled()
    expect(screen.getByRole('button', { name: /comprar ahora/i })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Aumentar cantidad' })).toBeDisabled()
  })

  it('sin gestión de stock nunca está agotado, aunque el stock sea 0', async () => {
    const user = userEvent.setup()
    await show({ ...simpleProduct, stock: 0, inStock: true, manageStock: false })

    expect(screen.getByText('Disponible')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /agregar al carrito/i }))
    expect(useCartStore.getState().items).toHaveLength(1)
  })

  it('el selector de cantidad se detiene en el stock', async () => {
    const user = userEvent.setup()
    await show({ ...simpleProduct, stock: 3 })

    const increase = screen.getByRole('button', { name: 'Aumentar cantidad' })
    await user.click(increase)
    await user.click(increase)
    expect(shownQuantity()).toBe('3')
    expect(increase).toBeDisabled()

    await user.click(screen.getByRole('button', { name: /agregar al carrito/i }))
    expect(useCartStore.getState().items[0].quantity).toBe(3)
  })

  it('un variable no da cifra hasta elegir la variante', async () => {
    const user = userEvent.setup()
    // El padre guarda la suma de sus variantes: mostrarla engañaba.
    await show({ ...variableProduct, stock: 3 })

    expect(screen.getByText('Disponible')).toBeInTheDocument()
    expect(screen.queryByText(/Últimas/)).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Rojo' }))
    expect(await screen.findByText('¡Últimas 5 unidades!')).toBeInTheDocument()
  })

  it('al elegir una variante con stock de sobra dice cuántas hay de esa', async () => {
    const user = userEvent.setup()
    await show({ ...variableProduct, stock: 20, variations: [{ ...variation, stock: 20 }] })

    expect(screen.getByText('Disponible')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Rojo' }))
    expect(await screen.findByText('20 disponibles')).toBeInTheDocument()
  })

  it('al cambiar a una variante con menos unidades, la cantidad baja a su tope', async () => {
    const user = userEvent.setup()
    const blue: ProductVariation = {
      ...variation,
      id: 11,
      sku: 'SKU-2-AZUL',
      stock: 2,
      attributes: { Color: 'Azul' },
      attributeIds: { color: 2 },
    }
    await show({ ...variableProduct, variations: [variation, blue], variantOptions: [colorButtons] })

    await user.click(screen.getByRole('button', { name: 'Rojo' }))
    const increase = screen.getByRole('button', { name: 'Aumentar cantidad' })
    await user.click(increase)
    await user.click(increase)
    await user.click(increase)
    expect(shownQuantity()).toBe('4')

    await user.click(screen.getByRole('button', { name: 'Azul' }))
    expect(shownQuantity()).toBe('2')
    await user.click(screen.getByRole('button', { name: /agregar al carrito/i }))
    expect(useCartStore.getState().items[0]).toMatchObject({ quantity: 2, variation: { id: 11 } })
  })
})

/**
 * Etapa 1 por rubro. La ficha arma los grupos con `variantOptions`: el Color con círculos, la Talla con botones o una
 * lista. Un valor agotado o sin combinación se ve tachado y no se elige; y una variante inactiva no se vende.
 */
describe('ProductDetail: variantes por rubro', () => {
  beforeEach(() => {
    localStorage.clear()
    useCartStore.setState({ items: [], totals: useCartStore.getInitialState().totals })
  })

  const image = (id: number, url: string, isFeatured = false) => ({ id, url, thumbnail: url, alt: null, isFeatured })

  function polera(name: string, attributeIds: Record<string, number>, overrides: Partial<ProductVariation> = {}) {
    return { ...variation, sku: `POLERA-${name}`, attributes: {}, attributeIds, ...overrides }
  }

  const color: VariantOption = {
    id: 1,
    name: 'Color',
    slug: 'color',
    type: 'swatch',
    values: [
      { id: 1, value: 'Rojo', slug: 'rojo', colorHex: '#d32f2f', sortOrder: 1 },
      { id: 2, value: 'Azul', slug: 'azul', colorHex: '#1565c0', sortOrder: 2 },
    ],
  }
  const talla: VariantOption = {
    id: 2,
    name: 'Talla',
    slug: 'talla',
    type: 'button',
    values: [
      { id: 3, value: 'S', slug: 's', colorHex: null, sortOrder: 1 },
      { id: 4, value: 'M', slug: 'm', colorHex: null, sortOrder: 2 },
    ],
  }

  // Rojo / S agotada, Rojo / M en oferta y con foto, Azul / S con foto, Azul / M inactiva.
  const poleraProduct: Product = {
    ...variableProduct,
    id: 3,
    slug: 'polera',
    name: 'Polera',
    featuredImage: 'http://demo.localhost/uploads/portada.png',
    images: [
      image(20, 'http://demo.localhost/uploads/portada.png', true),
      image(21, 'http://demo.localhost/uploads/rojo.png'),
      image(22, 'http://demo.localhost/uploads/azul.png'),
    ],
    variations: [
      polera('ROJO-S', { color: 1, talla: 3 }, { id: 30, stock: 0, inStock: false, image: 'http://demo.localhost/uploads/rojo.png' }),
      polera('ROJO-M', { color: 1, talla: 4 }, {
        id: 31,
        price: 6000,
        formattedPrice: '$6.000',
        compareAtPrice: 9000,
        stock: 5,
        image: 'http://demo.localhost/uploads/rojo.png',
      }),
      polera('AZUL-S', { color: 2, talla: 3 }, { id: 32, stock: 3, image: 'http://demo.localhost/uploads/azul.png' }),
      polera('AZUL-M', { color: 2, talla: 4 }, { id: 33, stock: 4, inStock: false, active: false }),
    ],
    variantOptions: [color, talla],
  }

  async function show(product: Product) {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue(product)
    vi.mocked(api.products.getRelated).mockResolvedValue([])
    renderAt(product.slug)
    await screen.findByRole('heading', { name: product.name })
  }

  it('muestra el color en círculos que dicen qué color son y si están elegidos', async () => {
    const user = userEvent.setup()
    await show(poleraProduct)

    const rojo = screen.getByRole('button', { name: 'Rojo' })
    expect(rojo).toHaveAttribute('title', 'Color: Rojo')
    expect(rojo).toHaveStyle({ backgroundColor: '#d32f2f' })
    expect(rojo).toHaveAttribute('aria-pressed', 'false')

    await user.click(rojo)

    expect(rojo).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('heading', { name: 'Color: Rojo' })).toBeInTheDocument()
  })

  it('tacha la talla agotada en el color elegido y no deja elegirla', async () => {
    const user = userEvent.setup()
    await show(poleraProduct)

    await user.click(screen.getByRole('button', { name: 'Rojo' }))
    const agotada = screen.getByRole('button', { name: 'S (agotado)' })
    expect(agotada).toHaveAttribute('aria-disabled', 'true')

    await user.click(agotada)

    expect(agotada).toHaveAttribute('aria-pressed', 'false')
    expect(screen.getByRole('button', { name: /agregar al carrito/i })).toBeDisabled()
  })

  it('una variante inactiva no se puede elegir', async () => {
    const user = userEvent.setup()
    await show(poleraProduct)

    await user.click(screen.getByRole('button', { name: 'Azul' }))

    expect(screen.getByRole('button', { name: 'M (no disponible)' })).toHaveAttribute('aria-disabled', 'true')
    expect(screen.getByRole('button', { name: 'S' })).not.toHaveAttribute('aria-disabled')
  })

  it('al cambiar de color se borra la talla que ya no combina, sin bloquear la elección', async () => {
    const user = userEvent.setup()
    await show(poleraProduct)

    await user.click(screen.getByRole('button', { name: 'Rojo' }))
    await user.click(screen.getByRole('button', { name: 'M' }))
    expect(screen.getByRole('button', { name: /agregar al carrito/i })).toBeEnabled()

    // Azul / M está inactiva: Azul se puede elegir igual, y la M deja de estar elegida.
    await user.click(screen.getByRole('button', { name: 'Azul' }))

    expect(screen.getByRole('button', { name: 'Azul' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'M (no disponible)' })).toHaveAttribute('aria-pressed', 'false')
    expect(screen.getByRole('button', { name: /agregar al carrito/i })).toBeDisabled()
  })

  it('cambia la foto principal a la del color elegido', async () => {
    const user = userEvent.setup()
    await show(poleraProduct)
    const main = screen.getByRole('img', { name: 'Polera' })
    expect(main).toHaveAttribute('src', 'http://demo.localhost/uploads/portada.png')

    await user.click(screen.getByRole('button', { name: 'Rojo' }))

    expect(main).toHaveAttribute('src', 'http://demo.localhost/uploads/rojo.png')
  })

  it('muestra el precio normal tachado de la variante rebajada y la agrega al carrito', async () => {
    const user = userEvent.setup()
    await show(poleraProduct)

    await user.click(screen.getByRole('button', { name: 'Rojo' }))
    await user.click(screen.getByRole('button', { name: 'M' }))

    expect(screen.getByText('$6.000')).toBeInTheDocument()
    expect(screen.getByText('Precio anterior:').parentElement).toHaveTextContent('$9.000')
    await user.click(screen.getByRole('button', { name: /agregar al carrito/i }))
    expect(useCartStore.getState().items[0].variation?.id).toBe(31)
  })

  it('no tacha un precio normal que no es mayor que el precio', async () => {
    const user = userEvent.setup()
    const sinRebaja: Product = {
      ...poleraProduct,
      variations: poleraProduct.variations.map((v) => (v.id === 31 ? { ...v, compareAtPrice: 6000 } : v)),
    }
    await show(sinRebaja)

    await user.click(screen.getByRole('button', { name: 'Rojo' }))
    await user.click(screen.getByRole('button', { name: 'M' }))

    expect(screen.queryByText('Precio anterior:')).not.toBeInTheDocument()
  })

  it('un atributo de tipo lista se elige en un desplegable, con las opciones agotadas deshabilitadas', async () => {
    const user = userEvent.setup()
    await show({ ...poleraProduct, variantOptions: [color, { ...talla, type: 'select' }] })

    await user.click(screen.getByRole('button', { name: 'Rojo' }))
    const select = screen.getByRole('combobox', { name: 'Talla' })
    expect(within(select).getByRole('option', { name: 'S (agotado)' })).toBeDisabled()

    await user.selectOptions(select, 'M')

    expect(screen.getByRole('button', { name: /agregar al carrito/i })).toBeEnabled()
  })

  it('un color sin código se muestra como botón con su nombre', async () => {
    await show({
      ...poleraProduct,
      variantOptions: [{ ...color, values: [{ ...color.values[0], colorHex: null }, color.values[1]] }, talla],
    })

    expect(screen.getByRole('button', { name: 'Rojo' })).toHaveTextContent('Rojo')
    expect(screen.getByRole('button', { name: 'Azul' })).toHaveTextContent('')
  })
})

describe('ProductDetail: solo retiro en tienda', () => {
  it('lo avisa antes de agregar al carrito, y solo en esos productos', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getRelated).mockResolvedValue([])
    vi.mocked(api.products.getBySlug).mockResolvedValue({ ...simpleProduct, pickupOnly: true })
    const { unmount } = renderAt(simpleProduct.slug)
    await screen.findByRole('heading', { name: simpleProduct.name })
    expect(screen.getByText('Solo retiro en tienda.')).toBeInTheDocument()
    unmount()

    vi.mocked(api.products.getBySlug).mockResolvedValue(simpleProduct)
    renderAt(simpleProduct.slug)
    await screen.findByRole('heading', { name: simpleProduct.name })
    expect(screen.queryByText('Solo retiro en tienda.')).not.toBeInTheDocument()
  })
})

describe('ProductDetail: SKU', () => {
  it('en un producto con variantes muestra el SKU de la elegida, y ninguno antes de elegir', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getBySlug).mockResolvedValue({ ...variableProduct, sku: 'VAR-PADRE' })
    vi.mocked(api.products.getRelated).mockResolvedValue([])
    const user = userEvent.setup()
    renderAt(variableProduct.slug)
    await screen.findByRole('heading', { name: variableProduct.name })

    expect(screen.queryByText(/^SKU:/)).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Rojo' }))

    expect(screen.getByText('SKU: SKU-2-ROJO')).toBeInTheDocument()
  })
})
