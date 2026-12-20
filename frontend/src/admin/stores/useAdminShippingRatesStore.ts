import { create } from 'zustand'
import adminApi, { type ShippingRateListParams } from '@/admin/services/adminApi'
import type { ShippingRateDto } from '@/admin/types/admin'

interface AdminShippingRatesState {
  rates: ShippingRateDto[]
  loading: boolean
  // La última consulta falló. Lo anterior se borra: se leería como el resultado de lo recién pedido.
  failed: boolean
  fetch: (params: ShippingRateListParams) => Promise<void>
  remove: (id: number) => Promise<void>
  toggleStatus: (id: number) => Promise<void>
}

// Al cambiar rápido de filtro salen varias consultas seguidas y pueden responder en otro orden.
// Solo cuenta la última: la respuesta, o el error, de una anterior se descarta.
let lastFetch = 0

export const useAdminShippingRatesStore = create<AdminShippingRatesState>((set, get) => ({
  rates: [],
  loading: false,
  failed: false,
  fetch: async (params) => {
    const current = ++lastFetch
    set({ loading: true, failed: false })
    try {
      const rates = await adminApi.shippingRates.list(params)
      if (current === lastFetch) set({ rates, loading: false })
    } catch (err) {
      if (current !== lastFetch) return
      set({ rates: [], loading: false, failed: true })
      throw err
    }
  },
  remove: async (id) => {
    await adminApi.shippingRates.delete(id)
    set({ rates: get().rates.filter((rate) => rate.id !== id) })
  },
  toggleStatus: async (id) => {
    const updated = await adminApi.shippingRates.toggleStatus(id)
    set({ rates: get().rates.map((rate) => (rate.id === id ? updated : rate)) })
  },
}))
