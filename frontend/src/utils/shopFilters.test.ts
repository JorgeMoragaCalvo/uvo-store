import { describe, expect, it } from 'vitest'
import { activeFilters, productCount, readShopFilters, toFilterParams, toggleOption } from './shopFilters'
import type { Category, Product, ProductFacets } from '@/types/api'

const facets: ProductFacets = {
  brands: [{ key: 'nike', name: 'Nike', colorHex: null, count: 3 }],
  attributes: [
    { key: 'talla', name: 'Talla', type: 'button', options: [{ key: 'm', name: 'M', colorHex: null, count: 2 }] },
  ],
  specs: [
    {
      key: 'proporcion',
      name: 'Proporción',
      type: null,
      options: [{ key: '1:2', name: '1:2', colorHex: null, count: 1 }],
    },
  ],
}

function labels(query: string, overrides: Partial<Parameters<typeof activeFilters>[1]> = {}, slug?: string) {
  return activeFilters(readShopFilters(new URLSearchParams(query), slug), {
    facets,
    categories: [{ slug: 'ropa', name: 'Ropa' } as Category],
    products: [],
    categoryIsPage: slug !== undefined,
    ...overrides,
  }).map((filter) => filter.label)
}

// Etapa 3 por rubro. De la URL a los filtros de la tienda, y al revés.
describe('readShopFilters', () => {
  it('reads repeated options, and a value keeps its comma and its colon', () => {
    const filters = readShopFilters(
      new URLSearchParams('brand=nike&brand=adidas&attr=talla:m&spec=diametro:2,5 mm&spec=proporcion:1:2'),
    )

    expect(filters.brand).toEqual(['nike', 'adidas'])
    expect(filters.attr).toEqual(['talla:m'])
    expect(filters.spec).toEqual(['diametro:2,5 mm', 'proporcion:1:2'])
  })

  it('ignores what the server ignores: empty, repeated or without a value', () => {
    const filters = readShopFilters(
      new URLSearchParams('brand=&brand=nike&brand=nike&attr=talla&attr=talla:&attr=:m&min_price=abc'),
    )

    expect(filters.brand).toEqual(['nike'])
    expect(filters.attr).toEqual([])
    expect(filters.minPrice).toBe('')
  })

  it('reads a link written by hand with the keys of the server, so its checkbox shows as checked', () => {
    const filters = readShopFilters(
      new URLSearchParams('attr=Talla:M&spec=Tipo de piel:Piel  Sensible&spec=material:Algodón&spec=material:algodon'),
    )

    expect(filters.attr).toEqual(['talla:m'])
    expect(filters.spec).toEqual(['tipo-de-piel:piel sensible', 'material:algodon'])
  })

  it('takes the category from the route over the one in the query', () => {
    expect(readShopFilters(new URLSearchParams('category=ropa'), 'calzado').category).toBe('calzado')
  })
})

describe('toFilterParams', () => {
  it('sends only what is set, and no product type even if an old link carries it', () => {
    const params = toFilterParams(readShopFilters(new URLSearchParams('attr=talla:m&min_price=1000&type=VARIABLE')))

    expect(JSON.parse(JSON.stringify(params))).toEqual({ attr: ['talla:m'], min_price: 1000 })
  })
})

describe('toggleOption', () => {
  it('adds an option at the end, and takes out only that one', () => {
    const params = new URLSearchParams('brand=nike&in_stock=true')

    toggleOption(params, 'brand', 'adidas')
    expect(params.getAll('brand')).toEqual(['nike', 'adidas'])

    toggleOption(params, 'brand', 'nike')
    expect(params.getAll('brand')).toEqual(['adidas'])
    expect(params.get('in_stock')).toBe('true')
  })
})

describe('activeFilters', () => {
  it('names each filter as the shop does', () => {
    expect(
      labels('search=polera&category=ropa&in_stock=true&on_sale=true&brand=nike&attr=talla:m&spec=proporcion:1:2'),
    ).toEqual([
      'Búsqueda: polera',
      'Categoría: Ropa',
      'Solo en stock',
      'En oferta',
      'Marca: Nike',
      'Talla: M',
      'Proporción: 1:2',
    ])
  })

  it('shows the price as one filter, and removes both ends with it', () => {
    expect(labels('min_price=1000')).toEqual(['Precio: desde $1.000'])
    expect(labels('max_price=5000')).toEqual(['Precio: hasta $5.000'])
    expect(labels('min_price=1000&max_price=5000')).toEqual(['Precio: $1.000 a $5.000'])

    const params = new URLSearchParams('min_price=1000&max_price=5000&brand=nike')
    const [price] = activeFilters(readShopFilters(params), {
      facets,
      categories: [],
      products: [],
      categoryIsPage: false,
    })
    price.remove(params)
    expect(params.toString()).toBe('brand=nike')
  })

  it('does not count the category when it is the page itself', () => {
    expect(labels('brand=nike', {}, 'ropa')).toEqual(['Marca: Nike'])
  })

  it('without the counts, names the brand from the products and the rest by their key', () => {
    const products = [{ brand: { id: 1, name: 'Nike', slug: 'nike' } } as Product]

    expect(labels('brand=nike&attr=talla:m', { facets: null, products })).toEqual(['Marca: Nike', 'talla: m'])
  })
})

describe('productCount', () => {
  it('reads naturally for one, none and thousands', () => {
    expect([0, 1, 12, 1200].map(productCount)).toEqual(['0 productos', '1 producto', '12 productos', '1.200 productos'])
  })
})
