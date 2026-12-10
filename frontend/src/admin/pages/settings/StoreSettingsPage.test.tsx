import { describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import StoreSettingsPage from './StoreSettingsPage'
import { useAdminStoreSettingsStore } from '@/admin/stores/useAdminStoreSettingsStore'
import type { StoreSettingsDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

/**
 * GAP-19. Cada tienda elige sus colores, y el storefront pone texto blanco sobre el primario. El rosa que venía por
 * defecto (#E91E63) daba 4,34:1 y axe lo marcó en todas las páginas: el panel avisa cuando un color no llega a 4,5:1.
 */
const BASE: StoreSettingsDto = {
  id: 1,
  storeName: 'Tienda',
  storeDescription: null,
  storeLogo: null,
  storeFavicon: null,
  primaryColor: '#d81b60',
  secondaryColor: '#9c27b0',
  accentColor: '#ffd700',
  darkColor: '#1f2937',
  showHero: true,
  heroAutoplaySpeed: 5000,
  showCategories: true,
  categoriesTitle: null,
  categoriesLimit: 6,
  showNewProducts: true,
  newProductsTitle: null,
  newProductsLimit: 8,
  newProductsDays: 30,
  showFeaturedProducts: true,
  featuredProductsTitle: null,
  featuredProductsLimit: 8,
  showDeals: true,
  dealsTitle: null,
  dealsLimit: 8,
  showBenefits: true,
  benefit1Icon: null,
  benefit1Title: null,
  benefit1Description: null,
  benefit2Icon: null,
  benefit2Title: null,
  benefit2Description: null,
  benefit3Icon: null,
  benefit3Title: null,
  benefit3Description: null,
  benefit4Icon: null,
  benefit4Title: null,
  benefit4Description: null,
  contactEmail: null,
  contactPhone: null,
  whatsappNumber: null,
  facebookUrl: null,
  instagramUrl: null,
  twitterUrl: null,
  tiktokUrl: null,
  metaTitle: null,
  metaDescription: null,
  metaKeywords: null,
  legalName: null,
  legalTaxId: null,
  legalAddress: null,
  withdrawalRightExcluded: false,
}

function renderWith(settings: StoreSettingsDto) {
  useAdminStoreSettingsStore.setState({ settings, loading: false, fetch: async () => {} })
  return render(<StoreSettingsPage />)
}

describe('StoreSettingsPage: contraste de los colores de marca', () => {
  it('does not warn with the default colors', () => {
    renderWith(BASE)
    expect(screen.queryByText(/Contraste bajo/)).not.toBeInTheDocument()
  })

  it('warns under the primary color, tied to its input, when it falls short of 4.5:1 against white', () => {
    renderWith({ ...BASE, primaryColor: '#e91e63' })

    const primary = screen.getByLabelText('Primario')
    expect(primary).toHaveAccessibleDescription(/Contraste bajo \(4,34:1; el mínimo es 4,5:1\).*botones/)
  })

  it('checks the accent against the dark color, which is the badge text', () => {
    renderWith(BASE)
    fireEvent.change(screen.getByLabelText('Oscuro'), { target: { value: '#999999' } })

    expect(screen.getByLabelText('Acento')).toHaveAccessibleDescription(/Destacado/)
    expect(screen.getByLabelText('Oscuro')).toHaveAccessibleDescription(/títulos y precios/)
  })

  it('removes the warning once the color is fixed', () => {
    renderWith({ ...BASE, primaryColor: '#e91e63' })
    fireEvent.change(screen.getByLabelText('Primario'), { target: { value: '#d81b60' } })

    expect(screen.queryByText(/Contraste bajo/)).not.toBeInTheDocument()
  })
})

describe('StoreSettingsPage: medidas recomendadas del logo y el favicon', () => {
  it('describes each file input with its recommended size', () => {
    renderWith(BASE)

    // Exactos: los botones «?» de al lado se llaman «Ayuda: Logo» y «Ayuda: Favicon».
    expect(screen.getByLabelText('Logo', { exact: true })).toHaveAccessibleDescription(
      'Recomendado: 108 px de alto (hasta unos 430 px de ancho), PNG con fondo transparente, hasta 30 KB.',
    )
    expect(screen.getByLabelText('Favicon', { exact: true })).toHaveAccessibleDescription('Recomendado: 512×512 px, PNG, hasta 30 KB.')
  })

  it('explains the favicon with «?»', async () => {
    renderWith(BASE)

    fireEvent.click(screen.getByRole('button', { name: 'Ayuda: Favicon' }))

    expect(await screen.findByText(/se ve a 16 o 32 px/)).toBeInTheDocument()
  })
})

/**
 * Los números de «Secciones del home» solo tenían un texto de ejemplo («Límite», «Días») que desaparece apenas el
 * campo tiene valor: se veían cifras sueltas. Ahora llevan etiqueta, y el «?» del título explica cada uno.
 */
describe('StoreSettingsPage: secciones del home', () => {
  it('labels every number, starting the accessible name with the visible label', () => {
    renderWith(BASE)

    expect(screen.getAllByText('Cantidad a mostrar')).toHaveLength(4)
    expect(screen.getByLabelText('Cantidad a mostrar: categorías')).toHaveValue(6)
    expect(screen.getByLabelText('Cantidad a mostrar: productos nuevos')).toHaveValue(8)
    expect(screen.getByLabelText('Cantidad a mostrar: destacados')).toHaveValue(8)
    expect(screen.getByLabelText('Cantidad a mostrar: ofertas')).toHaveValue(8)
    expect(screen.getByLabelText('Días como nuevo')).toHaveValue(30)
  })

  it('opens a modal with «?» that explains the numbers, and closes it with «Cerrar»', async () => {
    renderWith(BASE)

    fireEvent.click(screen.getByRole('button', { name: 'Ayuda: Secciones del home' }))

    const dialog = await screen.findByRole('dialog', { name: 'Secciones del home' })
    expect(dialog).toHaveTextContent(/Días como nuevo: cuántos días cuenta como nuevo un producto/)

    fireEvent.click(screen.getByRole('button', { name: 'Cerrar' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
  })
})
