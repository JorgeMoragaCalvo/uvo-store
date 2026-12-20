import { afterEach, describe, expect, it, vi } from 'vitest'
import api from './api'

// Etapa 3 por rubro. El servidor lee `brand=nike&brand=adidas`; axios, por omisión, manda `brand[]=`, que se ignoraría sin
// error: la tienda mostraría todo con el filtro marcado.
describe('api.products', () => {
  afterEach(() => vi.restoreAllMocks())

  it.each([
    ['getAll', '/api/v1/products'],
    ['getFacets', '/api/v1/products/facets'],
  ] as const)('%s repeats the parameter of a filter with several options', (method, path) => {
    const open = vi.spyOn(XMLHttpRequest.prototype, 'open')
    vi.spyOn(XMLHttpRequest.prototype, 'send').mockImplementation(() => {})

    void api.products[method]({ brand: ['nike', 'adidas'], spec: ['diametro:2,5 mm'], in_stock: undefined })

    return vi.waitFor(() => {
      const url = new URL(open.mock.calls[0][1])
      expect(url.pathname).toBe(path)
      expect([...url.searchParams]).toEqual([
        ['brand', 'nike'],
        ['brand', 'adidas'],
        ['spec', 'diametro:2,5 mm'],
      ])
    })
  })
})
