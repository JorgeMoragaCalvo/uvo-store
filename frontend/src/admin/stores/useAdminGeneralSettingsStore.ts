import { create } from 'zustand'
import adminApi from '@/admin/services/adminApi'
import type { GeneralSettingsDto, GeneralSettingsUpdateRequest } from '@/admin/types/admin'

interface AdminGeneralSettingsState {
  settings: GeneralSettingsDto | null
  loading: boolean
  // No cargó: la página lo dice en vez de mostrarse vacía.
  failed: boolean
  fetch: () => Promise<void>
  update: (settings: GeneralSettingsUpdateRequest) => Promise<GeneralSettingsDto>
}

export const useAdminGeneralSettingsStore = create<AdminGeneralSettingsState>((set) => ({
  settings: null,
  loading: false,
  failed: false,
  fetch: async () => {
    set({ loading: true, failed: false })
    try {
      const settings = await adminApi.generalSettings.get()
      set({ settings, loading: false })
    } catch (err) {
      set({ loading: false, failed: true })
      throw err
    }
  },
  update: async (settings) => {
    const updated = await adminApi.generalSettings.update(settings)
    set({ settings: updated })
    return updated
  },
}))
