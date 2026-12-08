import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { PublicStoreSettings } from '@/types/api'

vi.mock('@/services/api', () => ({
  default: {
    storeSettings: { get: vi.fn() },
    homeBanners: { getAll: vi.fn() },
    categories: { getAll: vi.fn() },
  },
}))

const settings = {
  storeName: 'Tienda de prueba',
  primaryColor: '#111111',
  secondaryColor: '#222222',
  accentColor: '#333333',
  darkColor: '#000000',
} as PublicStoreSettings

describe('useStoreSettingsStore', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    document.documentElement.style.removeProperty('--color-primary')
    // El mismo enlace que trae index.html.
    document.head.querySelectorAll('link[rel="icon"]').forEach((link) => link.remove())
    const icon = document.createElement('link')
    icon.rel = 'icon'
    icon.type = 'image/svg+xml'
    icon.setAttribute('href', '/favicon.svg')
    document.head.appendChild(icon)
    const { useStoreSettingsStore } = await import('./useStoreSettingsStore')
    useStoreSettingsStore.setState({ settings: null, banners: [], categories: [], loading: false, loaded: false, error: null })
  })

  it('loads settings, banners and categories, and applies the theme colors', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.storeSettings.get).mockResolvedValue(settings)
    vi.mocked(api.homeBanners.getAll).mockResolvedValue([])
    vi.mocked(api.categories.getAll).mockResolvedValue([])
    const { useStoreSettingsStore } = await import('./useStoreSettingsStore')

    await useStoreSettingsStore.getState().fetchAll()

    expect(useStoreSettingsStore.getState().settings?.storeName).toBe('Tienda de prueba')
    expect(useStoreSettingsStore.getState().loaded).toBe(true)
    expect(document.documentElement.style.getPropertyValue('--color-primary')).toBe('#111111')
  })

  it('uses the uploaded favicon in the browser tab', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.storeSettings.get).mockResolvedValue({ ...settings, storeFavicon: '/uploads/favicon.png' })
    vi.mocked(api.homeBanners.getAll).mockResolvedValue([])
    vi.mocked(api.categories.getAll).mockResolvedValue([])
    const { useStoreSettingsStore } = await import('./useStoreSettingsStore')

    await useStoreSettingsStore.getState().fetchAll()

    const link = document.head.querySelector('link[rel="icon"]')
    expect(link?.getAttribute('href')).toBe('/uploads/favicon.png')
    // Con type="image/svg+xml" el navegador ignoraría el PNG.
    expect(link?.hasAttribute('type')).toBe(false)
  })

  it('keeps the generic favicon when the store has not uploaded one', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.storeSettings.get).mockResolvedValue({ ...settings, storeFavicon: null })
    vi.mocked(api.homeBanners.getAll).mockResolvedValue([])
    vi.mocked(api.categories.getAll).mockResolvedValue([])
    const { useStoreSettingsStore } = await import('./useStoreSettingsStore')

    await useStoreSettingsStore.getState().fetchAll()

    const link = document.head.querySelector('link[rel="icon"]')
    expect(link?.getAttribute('href')).toBe('/favicon.svg')
    expect(link?.getAttribute('type')).toBe('image/svg+xml')
  })

  it('does not fetch again once already loaded', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.storeSettings.get).mockResolvedValue(settings)
    vi.mocked(api.homeBanners.getAll).mockResolvedValue([])
    vi.mocked(api.categories.getAll).mockResolvedValue([])
    const { useStoreSettingsStore } = await import('./useStoreSettingsStore')

    await useStoreSettingsStore.getState().fetchAll()
    await useStoreSettingsStore.getState().fetchAll()

    expect(api.storeSettings.get).toHaveBeenCalledTimes(1)
  })

  it('sets an error message when loading fails', async () => {
    const api = (await import('@/services/api')).default
    // Sin respuesta del servidor: el mensaje de axios ("Network Error") no llega al comprador.
    vi.mocked(api.storeSettings.get).mockRejectedValue({ message: 'Network Error' })
    vi.mocked(api.homeBanners.getAll).mockResolvedValue([])
    vi.mocked(api.categories.getAll).mockResolvedValue([])
    const { useStoreSettingsStore } = await import('./useStoreSettingsStore')

    await useStoreSettingsStore.getState().fetchAll()

    expect(useStoreSettingsStore.getState().error).toMatch(/no pudimos conectar/i)
    expect(useStoreSettingsStore.getState().loaded).toBe(false)
  })
})
