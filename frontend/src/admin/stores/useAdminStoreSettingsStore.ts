import { create } from 'zustand'
import adminApi from '@/admin/services/adminApi'
import type { StoreSettingsDto } from '@/admin/types/admin'

interface AdminStoreSettingsState {
  settings: StoreSettingsDto | null
  loading: boolean
  // No cargó: la página lo dice en vez de mostrarse vacía.
  failed: boolean
  fetch: () => Promise<void>
  update: (formData: FormData) => Promise<void>
}

export const useAdminStoreSettingsStore = create<AdminStoreSettingsState>((set) => ({
  settings: null,
  loading: false,
  failed: false,
  fetch: async () => {
    set({ loading: true, failed: false })
    try {
      const settings = await adminApi.storeSettings.get()
      set({ settings, loading: false })
    } catch (err) {
      set({ loading: false, failed: true })
      throw err
    }
  },
  update: async (formData) => {
    const updated = await adminApi.storeSettings.update(formData)
    set({ settings: updated })
  },
}))
