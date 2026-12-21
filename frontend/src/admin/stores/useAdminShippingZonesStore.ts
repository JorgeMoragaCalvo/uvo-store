import { create } from 'zustand'
import adminApi from '@/admin/services/adminApi'
import type { ShippingZoneDto } from '@/admin/types/admin'

interface AdminShippingZonesState {
  zones: ShippingZoneDto[]
  loading: boolean
  // La última consulta falló. Lo anterior se borra: se leería como el resultado de lo recién pedido.
  failed: boolean
  fetch: (search?: string) => Promise<void>
  remove: (id: number) => Promise<void>
  toggleStatus: (id: number) => Promise<void>
}

// Al escribir en el buscador salen varias consultas seguidas y pueden responder en otro orden.
// Solo cuenta la última: la respuesta, o el error, de una anterior se descarta.
let lastFetch = 0

export const useAdminShippingZonesStore = create<AdminShippingZonesState>((set, get) => ({
  zones: [],
  loading: false,
  failed: false,
  fetch: async (search) => {
    const current = ++lastFetch
    set({ loading: true, failed: false })
    try {
      const zones = await adminApi.shippingZones.list(search)
      if (current === lastFetch) set({ zones, loading: false })
    } catch (err) {
      if (current !== lastFetch) return
      set({ zones: [], loading: false, failed: true })
      throw err
    }
  },
  remove: async (id) => {
    await adminApi.shippingZones.delete(id)
    set({ zones: get().zones.filter((zone) => zone.id !== id) })
  },
  toggleStatus: async (id) => {
    const updated = await adminApi.shippingZones.toggleStatus(id)
    set({ zones: get().zones.map((zone) => (zone.id === id ? updated : zone)) })
  },
}))
