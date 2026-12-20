import { create } from 'zustand'
import type { Page } from '@/types/api'
import adminApi, { type CustomerListParams } from '@/admin/services/adminApi'
import type { AdminCustomerDetailDto, AdminCustomerSummaryDto, AdminOrderSummary } from '@/admin/types/admin'

interface AdminCustomersState {
  data: Page<AdminCustomerSummaryDto> | null
  loading: boolean
  detail: AdminCustomerDetailDto | null
  detailLoading: boolean
  orders: Page<AdminOrderSummary> | null
  ordersLoading: boolean
  fetchList: (params: CustomerListParams) => Promise<void>
  fetchDetail: (id: number) => Promise<void>
  fetchOrders: (customerId: number, page: number) => Promise<void>
  remove: (id: number) => Promise<void>
  refreshDetail: () => Promise<void>
}

// Al escribir en el buscador salen varias consultas seguidas y pueden responder en otro orden.
// Solo cuenta la última: la respuesta, o el error, de una anterior se descarta.
let lastFetch = 0
// Lo mismo con las órdenes de un cliente, al pasar rápido de página o de un cliente a otro.
let lastOrdersFetch = 0
// Y con la ficha: abrir un cliente, volver y abrir otro enseguida.
let lastDetailFetch = 0

export const useAdminCustomersStore = create<AdminCustomersState>((set, get) => ({
  data: null,
  loading: false,
  detail: null,
  detailLoading: false,
  orders: null,
  ordersLoading: false,
  fetchList: async (params) => {
    const current = ++lastFetch
    set({ loading: true })
    try {
      const data = await adminApi.customers.list(params)
      if (current === lastFetch) set({ data, loading: false })
    } catch (err) {
      if (current !== lastFetch) return
      set({ loading: false })
      throw err
    }
  },
  fetchDetail: async (id) => {
    const current = ++lastDetailFetch
    // Las órdenes de la ficha anterior, cargadas o en camino, no son de este cliente.
    lastOrdersFetch++
    set({ detailLoading: true, orders: null, ordersLoading: false })
    try {
      const detail = await adminApi.customers.getById(id)
      if (current === lastDetailFetch) set({ detail, detailLoading: false })
    } catch (err) {
      if (current !== lastDetailFetch) return
      set({ detailLoading: false })
      throw err
    }
  },
  fetchOrders: async (customerId, page) => {
    const current = ++lastOrdersFetch
    set({ ordersLoading: true })
    try {
      const orders = await adminApi.customers.getOrders(customerId, page)
      if (current === lastOrdersFetch) set({ orders, ordersLoading: false })
    } catch (err) {
      if (current !== lastOrdersFetch) return
      set({ ordersLoading: false })
      throw err
    }
  },
  remove: async (id) => {
    await adminApi.customers.delete(id)
    const data = get().data
    if (data) {
      set({ data: { ...data, content: data.content.filter((customer) => customer.id !== id) } })
    }
  },
  refreshDetail: async () => {
    const detail = get().detail
    if (!detail) return
    const refreshed = await adminApi.customers.getById(detail.id)
    // Si mientras tanto se abrió otro cliente, la respuesta ya no es del que está a la vista.
    if (get().detail?.id === refreshed.id) set({ detail: refreshed })
  },
}))
