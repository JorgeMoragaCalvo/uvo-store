import { create } from 'zustand'
import api from '../services/api'
import { friendlyError } from '../services/errors'
import type { Category, HomeBanner, PublicStoreSettings } from '../types/api'

interface StoreSettingsState {
  settings: PublicStoreSettings | null
  banners: HomeBanner[]
  categories: Category[]
  loading: boolean
  loaded: boolean
  error: string | null
  fetchAll: () => Promise<void>
}

function applyTheme(settings: PublicStoreSettings) {
  const root = document.documentElement.style
  root.setProperty('--color-primary', settings.primaryColor)
  root.setProperty('--color-secondary', settings.secondaryColor)
  root.setProperty('--color-accent', settings.accentColor)
  root.setProperty('--color-dark', settings.darkColor)
}

// El favicon subido en «Config. de tienda» reemplaza el genérico de index.html. Se quita el type porque
// index.html declara image/svg+xml, y con ese tipo el navegador ignora un PNG. Sin favicon subido queda el genérico.
function applyFavicon(favicon: string | null) {
  if (!favicon) return
  const link = document.head.querySelector<HTMLLinkElement>('link[rel="icon"]')
  if (!link) return
  link.removeAttribute('type')
  link.href = favicon
}

export const useStoreSettingsStore = create<StoreSettingsState>((set, get) => ({
  settings: null,
  banners: [],
  categories: [],
  loading: false,
  loaded: false,
  error: null,

  async fetchAll() {
    if (get().loading || get().loaded) return
    set({ loading: true, error: null })

    try {
      const [settings, banners, categories] = await Promise.all([
        api.storeSettings.get(),
        api.homeBanners.getAll(),
        api.categories.getAll(),
      ])
      applyTheme(settings)
      applyFavicon(settings.storeFavicon)
      set({ settings, banners, categories, loading: false, loaded: true })
    } catch (error) {
      set({ loading: false, error: friendlyError(error, 'No pudimos cargar la tienda. Inténtalo de nuevo en unos minutos.') })
    }
  },
}))
