import { create } from 'zustand'
import type { Page } from '@/types/api'
import adminApi, { type OrderListParams } from '@/admin/services/adminApi'
import type { AdminOrderDetail, AdminOrderSummary } from '@/admin/types/admin'

interface AdminOrdersState {
  data: Page<AdminOrderSummary> | null
  loading: boolean
  // La última consulta falló. Lo anterior se borra: se leería como el resultado de lo recién pedido.
  failed: boolean
  detail: AdminOrderDetail | null
  detailLoading: boolean
  // La ficha que no cargó.
  failedDetailId: number | null
  fetchList: (params: OrderListParams) => Promise<void>
  fetchDetail: (id: number) => Promise<void>
  applyDetailUpdate: (action: () => Promise<AdminOrderDetail>) => Promise<void>
}

// Al escribir en el buscador o cambiar de pestaña salen varias consultas seguidas y pueden responder en otro orden.
// Solo cuenta la última: la respuesta, o el error, de una anterior se descarta.
let lastFetch = 0
// Lo mismo con la ficha: abrir una orden, volver y abrir otra enseguida.
let lastDetailFetch = 0

export const useAdminOrdersStore = create<AdminOrdersState>((set, get) => ({
  data: null,
  loading: false,
  failed: false,
  detail: null,
  detailLoading: false,
  failedDetailId: null,
  fetchList: async (params) => {
    const current = ++lastFetch
    set({ loading: true, failed: false })
    try {
      const data = await adminApi.orders.list(params)
      if (current === lastFetch) set({ data, loading: false })
    } catch (err) {
      if (current !== lastFetch) return
      set({ data: null, loading: false, failed: true })
      throw err
    }
  },
  fetchDetail: async (id) => {
    const current = ++lastDetailFetch
    set({ detailLoading: true, failedDetailId: null })
    try {
      const detail = await adminApi.orders.getById(id)
      if (current === lastDetailFetch) set({ detail, detailLoading: false })
    } catch (err) {
      if (current !== lastDetailFetch) return
      set({ detailLoading: false, failedDetailId: id })
      throw err
    }
  },
  applyDetailUpdate: async (action) => {
    const detail = await action()
    // Si mientras tanto se abrió otra orden, la respuesta ya no es de la que está a la vista.
    if (get().detail?.id === detail.id) set({ detail })
  },
}))
