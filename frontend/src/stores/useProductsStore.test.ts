import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Page, Product } from '@/types/api'

vi.mock('@/services/api', () => ({
  default: {
    products: {
      getAll: vi.fn(),
    },
  },
}))

function product(overrides: Partial<Product> = {}): Product {
  return {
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
    ...overrides,
  }
}

function page(content: Product[], number = 0, totalPages = 1): Page<Product> {
  return { content, totalElements: content.length, totalPages, number, size: 12 }
}

describe('useProductsStore', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    const { useProductsStore } = await import('./useProductsStore')
    useProductsStore.setState({ products: [], totalElements: 0, totalPages: 0, page: 1, loading: false, error: null })
  })

  it('stores the results and converts the 0-based page to 1-based', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getAll).mockResolvedValue(page([product()], 2, 5))
    const { useProductsStore } = await import('./useProductsStore')

    await useProductsStore.getState().search({ page: 3 })

    expect(useProductsStore.getState().products).toHaveLength(1)
    expect(useProductsStore.getState().page).toBe(3)
    expect(useProductsStore.getState().totalPages).toBe(5)
    expect(useProductsStore.getState().loading).toBe(false)
  })

  it('sets an error message and stops loading when the search fails', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.products.getAll).mockRejectedValue({ status: 500, message: 'Ocurrió un error inesperado' })
    const { useProductsStore } = await import('./useProductsStore')

    await useProductsStore.getState().search({})

    expect(useProductsStore.getState().error).toBe('No pudimos cargar los productos. Inténtalo de nuevo en unos minutos.')
    expect(useProductsStore.getState().loading).toBe(false)
  })

  // Etapa 3 por rubro. Al marcar dos casillas seguidas, la primera respuesta puede llegar después que la segunda.
  it('ignores the answer, or the failure, of a search that is no longer the last one', async () => {
    const api = (await import('@/services/api')).default
    const answers: { resolve: (value: Page<Product>) => void; reject: (reason: unknown) => void }[] = []
    vi.mocked(api.products.getAll).mockImplementation(
      () => new Promise((resolve, reject) => void answers.push({ resolve, reject })),
    )
    const { useProductsStore } = await import('./useProductsStore')
    const { search } = useProductsStore.getState()

    const searches = [search({ brand: ['nike'] }), search({}), search({ brand: ['nike', 'adidas'] })]
    answers[0].resolve(page([product({ name: 'Vieja' })]))
    answers[1].reject({ status: 500 })
    await Promise.all(searches.slice(0, 2))
    expect(useProductsStore.getState()).toMatchObject({ products: [], loading: true, error: null })

    answers[2].resolve(page([product({ name: 'Última' })]))
    await searches[2]
    expect(useProductsStore.getState().products.map((found) => found.name)).toEqual(['Última'])
    expect(useProductsStore.getState().loading).toBe(false)
  })
})
