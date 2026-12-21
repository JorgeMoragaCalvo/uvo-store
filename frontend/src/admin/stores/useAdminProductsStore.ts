import { create } from 'zustand'
import type { Page } from '@/types/api'
import adminApi, { type ProductListParams } from '@/admin/services/adminApi'
import type { DeletionOutcome, ProductDto } from '@/admin/types/admin'

interface AdminProductsState {
  data: Page<ProductDto> | null
  loading: boolean
  // La última consulta falló. Lo anterior se borra: se leería como el resultado de lo recién pedido.
  failed: boolean
  fetch: (params: ProductListParams) => Promise<void>
  toggleActive: (id: number) => Promise<ProductDto>
  // V40. Borrado o descontinuado, la fila sale de la vista actual: la lista normal no muestra descontinuados.
  remove: (id: number) => Promise<DeletionOutcome>
  // Sale de la vista de descontinuados y vuelve, inactivo, a la lista normal.
  restore: (id: number) => Promise<void>
}

export const useAdminProductsStore = create<AdminProductsState>((set, get) => {
  // Al escribir en el buscador salen varias consultas seguidas y pueden responder en otro orden. Solo cuenta la última:
  // la respuesta, o el error, de una anterior se descarta.
  let lastFetch = 0

  function dropRow(id: number) {
    const data = get().data
    if (data) {
      set({ data: { ...data, content: data.content.filter((p) => p.id !== id) } })
    }
  }

  return {
    data: null,
    loading: false,
    failed: false,
    fetch: async (params) => {
      const current = ++lastFetch
      set({ loading: true, failed: false })
      try {
        const data = await adminApi.products.list(params)
        if (current === lastFetch) set({ data, loading: false })
      } catch (err) {
        if (current !== lastFetch) return
        set({ data: null, loading: false, failed: true })
        throw err
      }
    },
    toggleActive: async (id) => {
      const updated = await adminApi.products.toggleActive(id)
      const data = get().data
      if (data) {
        set({ data: { ...data, content: data.content.map((p) => (p.id === updated.id ? updated : p)) } })
      }
      return updated
    },
    remove: async (id) => {
      const { outcome } = await adminApi.products.delete(id)
      dropRow(id)
      return outcome
    },
    restore: async (id) => {
      await adminApi.products.restore(id)
      dropRow(id)
    },
  }
})
