import { create } from 'zustand'
import adminApi from '@/admin/services/adminApi'
import type { CategoryDto, DeletionOutcome } from '@/admin/types/admin'

interface AdminCategoriesState {
  categories: CategoryDto[]
  loading: boolean
  // La última consulta falló. Lo anterior se borra: se leería como el resultado de lo recién pedido.
  failed: boolean
  // V40. Sin argumento, las vigentes; con true, solo las descontinuadas.
  fetch: (discontinued?: boolean) => Promise<void>
  // Borrada o descontinuada, la fila sale de la vista actual: la lista normal no muestra descontinuadas.
  remove: (id: number) => Promise<DeletionOutcome>
  // Sale de la vista de descontinuadas y vuelve, inactiva, a la lista normal.
  restore: (id: number) => Promise<void>
}

// Al pasar rápido de las vigentes a las descontinuadas salen varias consultas seguidas y pueden responder en otro orden.
// Solo cuenta la última: la respuesta, o el error, de una anterior se descarta.
let lastFetch = 0

export const useAdminCategoriesStore = create<AdminCategoriesState>((set, get) => ({
  categories: [],
  loading: false,
  failed: false,
  fetch: async (discontinued = false) => {
    const current = ++lastFetch
    set({ loading: true, failed: false })
    try {
      const categories = await adminApi.categories.list(discontinued)
      if (current === lastFetch) set({ categories, loading: false })
    } catch (err) {
      if (current !== lastFetch) return
      set({ categories: [], loading: false, failed: true })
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
