import { create } from 'zustand'
import adminApi from '@/admin/services/adminApi'
import type { PaymentGateway, PaymentGatewayAvailability, PaymentGatewayConfigDto } from '@/admin/types/admin'

interface AdminPaymentGatewaysState {
  configs: PaymentGatewayConfigDto[]
  availability: PaymentGatewayAvailability[]
  loading: boolean
  // No cargó: la página lo dice en vez de mostrarse vacía.
  failed: boolean
  fetch: () => Promise<void>
  update: (gateway: PaymentGateway, enabled: boolean, credentials: Record<string, string>) => Promise<void>
}

export const useAdminPaymentGatewaysStore = create<AdminPaymentGatewaysState>((set, get) => ({
  configs: [],
  availability: [],
  loading: false,
  failed: false,
  fetch: async () => {
    set({ loading: true, failed: false })
    try {
      const [configs, availability] = await Promise.all([
        adminApi.paymentGateways.list(),
        adminApi.paymentGateways.availability(),
      ])
      set({ configs, availability, loading: false })
    } catch (err) {
      set({ loading: false, failed: true })
      throw err
    }
  },
  update: async (gateway, enabled, credentials) => {
    const updated = await adminApi.paymentGateways.update(gateway, enabled, credentials)
    const existing = get().configs
    const withoutGateway = existing.filter((c) => c.gateway !== gateway)
    set({ configs: [...withoutGateway, updated] })
  },
}))
