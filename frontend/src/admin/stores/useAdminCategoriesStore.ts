import { create } from 'zustand'
import adminApi from '@/admin/services/adminApi'
import type { CategoryDto, DeletionOutcome } from '@/admin/types/admin'

interface AdminCategoriesState {
  categories: CategoryDto[]
  loading: boolean
  // V40. Sin argumento, las vigentes; con true, solo las descontinuadas.
  fetch: (discontinued?: boolean) => Promise<void>
  // Borrada o descontinuada, la fila sale de la vista actual: la lista normal no muestra descontinuadas.
  remove: (id: number) => Promise<DeletionOutcome>
  // Sale de la vista de descontinuadas y vuelve, inactiva, a la lista normal.
  restore: (id: number) => Promise<void>
}

export const useAdminCategoriesStore = create<AdminCategoriesState>((set, get) => ({
  categories: [],
  loading: false,
  fetch: async (discontinued = false) => {
    set({ loading: true })
    try {
      const categories = await adminApi.categories.list(discontinued)
      set({ categories, loading: false })
    } catch (err) {
      set({ loading: false })
      throw err
    }
  },
  remove: async (id) => {
    const { outcome } = await adminApi.categories.delete(id)
    set({ categories: get().categories.filter((c) => c.id !== id) })
    return outcome
  },
  restore: async (id) => {
    await adminApi.categories.restore(id)
    set({ categories: get().categories.filter((c) => c.id !== id) })
  },
}))
