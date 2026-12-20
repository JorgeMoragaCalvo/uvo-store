import { create } from 'zustand'
import type { Page } from '@/types/api'
import adminApi, { type CouponListParams } from '@/admin/services/adminApi'
import type { CouponDto } from '@/admin/types/admin'

interface AdminCouponsState {
  data: Page<CouponDto> | null
  loading: boolean
  fetchList: (params: CouponListParams) => Promise<void>
  remove: (id: number) => Promise<void>
  toggleStatus: (id: number) => Promise<void>
}

// Al escribir en el buscador salen varias consultas seguidas y pueden responder en otro orden.
// Solo cuenta la última: la respuesta, o el error, de una anterior se descarta.
let lastFetch = 0

export const useAdminCouponsStore = create<AdminCouponsState>((set, get) => ({
  data: null,
  loading: false,
  fetchList: async (params) => {
    const current = ++lastFetch
    set({ loading: true })
    try {
      const data = await adminApi.coupons.list(params)
      if (current === lastFetch) set({ data, loading: false })
    } catch (err) {
      if (current !== lastFetch) return
      set({ loading: false })
      throw err
    }
  },
  remove: async (id) => {
    await adminApi.coupons.delete(id)
    const data = get().data
    if (data) {
      set({ data: { ...data, content: data.content.filter((coupon) => coupon.id !== id) } })
    }
  },
  toggleStatus: async (id) => {
    const updated = await adminApi.coupons.toggleStatus(id)
    const data = get().data
    if (data) {
      set({ data: { ...data, content: data.content.map((coupon) => (coupon.id === id ? updated : coupon)) } })
    }
  },
}))
