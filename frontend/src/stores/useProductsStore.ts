import { create } from 'zustand'
import api from '../services/api'
import { friendlyError } from '../services/errors'
import type { Product, ProductSearchParams } from '../types/api'

interface ProductsState {
  products: Product[]
  totalElements: number
  totalPages: number
  page: number
  loading: boolean
  error: string | null
  search: (params: ProductSearchParams) => Promise<void>
}

// Etapa 3 por rubro. La última búsqueda pedida. Al marcar dos casillas seguidas, la respuesta de la primera puede llegar
// después que la de la segunda: se ignora, o quedaría en pantalla con los filtros de la segunda.
let latestSearch = 0

export const useProductsStore = create<ProductsState>((set) => ({
  products: [],
  totalElements: 0,
  totalPages: 0,
  page: 1,
  loading: false,
  error: null,

  async search(params) {
    const current = ++latestSearch
    set({ loading: true, error: null })
    try {
      const result = await api.products.getAll(params)
      if (current !== latestSearch) return
      set({
        products: result.content,
        totalElements: result.totalElements,
        totalPages: result.totalPages,
        page: result.number + 1,
        loading: false,
      })
    } catch (error) {
      if (current !== latestSearch) return
      // PROD-24b. Un texto para el comprador, no el de axios.
      set({ loading: false, error: friendlyError(error, 'No pudimos cargar los productos. Inténtalo de nuevo en unos minutos.') })
    }
  },
}))
