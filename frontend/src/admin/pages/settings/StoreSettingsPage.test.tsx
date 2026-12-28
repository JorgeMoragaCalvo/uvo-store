import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import StoreSettingsPage from './StoreSettingsPage'
import { BENEFIT_ICONS } from '@/utils/benefitIcons'
import { suggestPalettes } from '@/utils/brandPalette'
import adminApi from '@/admin/services/adminApi'
import { useAdminStoreSettingsStore } from '@/admin/stores/useAdminStoreSettingsStore'
import type { BusinessTypeDto, StoreSettingsDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

// Etapa 4 por rubro. La tarjeta «Rubro» tiene sus propias pruebas (BusinessTypeCard.test.tsx).
vi.mock('@/admin/services/adminApi', () => ({
  default: { businessType: { get: vi.fn() } },
}))

const NO_TYPE: BusinessTypeDto = { businessType: 'OTHER', attributes: [], filters: [], benefits: [] }

beforeEach(() => {
  vi.mocked(adminApi.businessType.get).mockResolvedValue(NO_TYPE)
})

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

    // «Contraste bajo»: la línea de uso de cada color también nombra «Destacado» y los títulos.
    expect(screen.getByLabelText('Acento')).toHaveAccessibleDescription(/Contraste bajo.*Destacado/)
    expect(screen.getByLabelText('Oscuro')).toHaveAccessibleDescription(/Contraste bajo.*títulos y precios/)
  })

  it('removes the warning once the color is fixed', () => {
    renderWith({ ...BASE, primaryColor: '#e91e63' })
    fireEvent.change(screen.getByLabelText('Primario'), { target: { value: '#d81b60' } })

    expect(screen.queryByText(/Contraste bajo/)).not.toBeInTheDocument()
  })
})

/**
 * El panel no decía para qué servía cada color. Ahora cada uno dice dónde lo usa la tienda, y bajo los colores se
 * sugieren tres combinaciones de Secundario y Acento para el Primario elegido (el cálculo está en utils/brandPalette.ts).
 */
describe('StoreSettingsPage: combinaciones sugeridas de colores', () => {
  it('says where the store uses each color', () => {
    renderWith(BASE)

    expect(screen.getByLabelText('Primario')).toHaveAccessibleDescription('Botones y enlaces.')
    expect(screen.getByLabelText('Secundario')).toHaveAccessibleDescription('Textos de descripciones, categorías y menú.')
    expect(screen.getByLabelText('Acento')).toHaveAccessibleDescription('Etiqueta «Destacado» y fondo de Ofertas.')
    expect(screen.getByLabelText('Oscuro')).toHaveAccessibleDescription('Títulos, precios y el texto de «Destacado».')
  })

  it('fills Secundario and Acento with the combination picked, and marks it in use', async () => {
    const user = userEvent.setup()
    renderWith(BASE)
    const [complementary] = suggestPalettes(BASE.primaryColor, BASE.darkColor)

    const group = screen.getByRole('group', { name: 'Combinaciones sugeridas para tu primario' })
    expect(within(group).getAllByRole('button', { name: /^Usar combinación / })).toHaveLength(3)

    await user.click(screen.getByRole('button', { name: 'Usar combinación Complementaria' }))

    expect(screen.getByLabelText('Secundario')).toHaveValue(complementary.secondary)
    expect(screen.getByLabelText('Acento')).toHaveValue(complementary.accent)
    expect(screen.getByLabelText('Primario')).toHaveValue(BASE.primaryColor)
    expect(screen.getByLabelText('Oscuro')).toHaveValue(BASE.darkColor)
    expect(screen.getByRole('button', { name: 'En uso: combinación Complementaria' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Descartar cambios' })).toBeEnabled()
  })

  it('recomputes the combinations when the primary changes', async () => {
    const user = userEvent.setup()
    renderWith(BASE)

    fireEvent.change(screen.getByLabelText('Primario'), { target: { value: '#1e88e5' } })
    await user.click(screen.getByRole('button', { name: 'Usar combinación Análoga' }))

    const [, analogous] = suggestPalettes('#1e88e5', BASE.darkColor)
    expect(screen.getByLabelText('Secundario')).toHaveValue(analogous.secondary)
    expect(screen.getByLabelText('Acento')).toHaveValue(analogous.accent)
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

/**
 * El ícono de cada beneficio se escribía a mano, y solo cuatro nombres funcionaban: cualquier otro se guardaba sin
 * aviso y la tienda mostraba ✔️. Ahora se elige de una lista.
 */
describe('StoreSettingsPage: ícono de los beneficios', () => {
  beforeAll(() => {
    // El Select de Radix usa estas APIs del puntero y del scroll, que jsdom no implementa.
    Element.prototype.hasPointerCapture ??= () => false
    Element.prototype.releasePointerCapture ??= () => {}
    Element.prototype.scrollIntoView ??= () => {}
  })

  it('shows the saved icon by name', () => {
    renderWith({ ...BASE, benefit1Icon: 'truck' })

    expect(screen.getByRole('combobox', { name: 'Beneficio 1: ícono' })).toHaveTextContent('Camión (envíos)')
  })

  it('shows an unknown or empty icon blank, saying that the store draws ✔️', () => {
    renderWith({ ...BASE, benefit1Icon: 'Truck', benefit2Icon: null })

    expect(screen.getByRole('combobox', { name: 'Beneficio 1: ícono' })).toHaveTextContent('Sin elegir (se ve ✔️)')
    expect(screen.getByRole('combobox', { name: 'Beneficio 2: ícono' })).toHaveTextContent('Sin elegir (se ve ✔️)')
  })

  it('offers every icon, and saves the key of the one picked', async () => {
    const user = userEvent.setup()
    const update = vi.fn<(data: FormData) => Promise<void>>().mockResolvedValue(undefined)
    useAdminStoreSettingsStore.setState({ settings: { ...BASE, benefit1Icon: 'truck' }, loading: false, fetch: async () => {}, update })
    render(<StoreSettingsPage />)

    await user.click(screen.getByRole('combobox', { name: 'Beneficio 1: ícono' }))
    const listbox = await screen.findByRole('listbox')
    expect(within(listbox).getAllByRole('option')).toHaveLength(BENEFIT_ICONS.length)
    await user.click(within(listbox).getByRole('option', { name: 'Regalo' }))
    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }))

    await waitFor(() => expect(update).toHaveBeenCalledTimes(1))
    expect(update.mock.calls[0][0].get('benefit1Icon')).toBe('gift')
  })
})

/** Un update que, como el del store, deja la respuesta del servidor en el store (aquí, lo enviado). */
function savingUpdate(base: StoreSettingsDto) {
  return vi.fn(async (data: FormData) => {
    useAdminStoreSettingsStore.setState({ settings: { ...base, storeName: String(data.get('storeName')) } })
  })
}

/**
 * Solo había «Guardar cambios»: para deshacer había que recargar la página. «Cancelar», como en los otros formularios,
 * no tiene lista a la que volver: aquí vuelve a lo último guardado.
 */
describe('StoreSettingsPage: descartar cambios', () => {
  it('is disabled until something changes', async () => {
    const user = userEvent.setup()
    renderWith(BASE)

    const discard = screen.getByRole('button', { name: 'Descartar cambios' })
    expect(discard).toBeDisabled()

    await user.type(screen.getByLabelText('Nombre de la tienda'), ' nueva')

    expect(discard).toBeEnabled()
  })

  it('keeps the changes with «Seguir editando», and goes back to the saved values with «Descartar»', async () => {
    const user = userEvent.setup()
    renderWith(BASE)
    const name = screen.getByLabelText('Nombre de la tienda')
    await user.type(name, ' nueva')

    await user.click(screen.getByRole('button', { name: 'Descartar cambios' }))
    await user.click(await screen.findByRole('button', { name: 'Seguir editando' }))
    expect(name).toHaveValue('Tienda nueva')

    await user.click(screen.getByRole('button', { name: 'Descartar cambios' }))
    expect(await screen.findByRole('alertdialog', { name: '¿Descartar los cambios?' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Descartar' }))

    expect(name).toHaveValue('Tienda')
    expect(screen.getByRole('button', { name: 'Descartar cambios' })).toBeDisabled()
  })

  it('forgets a logo that was picked and not uploaded', async () => {
    const user = userEvent.setup()
    const update = savingUpdate(BASE)
    useAdminStoreSettingsStore.setState({ settings: BASE, loading: false, fetch: async () => {}, update })
    render(<StoreSettingsPage />)

    await user.upload(screen.getByLabelText('Logo', { exact: true }), new File(['png'], 'logo.png', { type: 'image/png' }))
    expect(screen.getByRole('button', { name: 'Descartar cambios' })).toBeEnabled()

    await user.click(screen.getByRole('button', { name: 'Descartar cambios' }))
    await user.click(await screen.findByRole('button', { name: 'Descartar' }))
    expect(screen.getByRole('button', { name: 'Descartar cambios' })).toBeDisabled()
    expect(screen.getByLabelText('Logo', { exact: true })).toHaveProperty('files.length', 0)

    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }))
    await waitFor(() => expect(update).toHaveBeenCalledTimes(1))
    expect(update.mock.calls[0][0].get('newLogo')).toBeNull()
  })

  it('takes what was saved as the new starting point', async () => {
    const user = userEvent.setup()
    const update = savingUpdate(BASE)
    useAdminStoreSettingsStore.setState({ settings: BASE, loading: false, fetch: async () => {}, update })
    render(<StoreSettingsPage />)

    await user.type(screen.getByLabelText('Nombre de la tienda'), ' nueva')
    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }))

    await waitFor(() => expect(update).toHaveBeenCalledTimes(1))
    await waitFor(() => expect(screen.getByRole('button', { name: 'Descartar cambios' })).toBeDisabled())
    expect(screen.getByLabelText('Nombre de la tienda')).toHaveValue('Tienda nueva')
  })
})

/**
 * El logo y el favicon elegidos no se veían hasta guardar. Ahora aparecen debajo de su campo, el logo a la altura del
 * encabezado y el favicon a 32 px, y «Quitar» los descarta sin tocar los guardados.
 */
describe('StoreSettingsPage: vista previa del logo y el favicon', () => {
  const png = (name: string) => new File(['png'], name, { type: 'image/png' })

  function renderSaving(settings: StoreSettingsDto) {
    const update = savingUpdate(settings)
    useAdminStoreSettingsStore.setState({ settings, loading: false, fetch: async () => {}, update })
    render(<StoreSettingsPage />)
    return update
  }

  it('shows the picked logo at the header height, and «Quitar» forgets it', async () => {
    const user = userEvent.setup()
    const update = renderSaving(BASE)

    await user.upload(screen.getByLabelText('Logo', { exact: true }), png('logo.png'))

    const preview = screen.getByRole('list', { name: 'Nuevo logo' })
    expect(within(preview).getByRole('img', { name: 'Vista previa de logo.png' })).toHaveClass('h-9', 'object-contain')
    expect(screen.getByText('Logo nuevo, sin guardar.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Descartar cambios' })).toBeEnabled()

    await user.click(screen.getByRole('button', { name: 'Quitar logo.png' }))

    expect(screen.queryByRole('list', { name: 'Nuevo logo' })).not.toBeInTheDocument()
    expect(screen.getByLabelText('Logo', { exact: true })).toHaveProperty('files.length', 0)
    expect(screen.getByRole('button', { name: 'Descartar cambios' })).toBeDisabled()

    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }))
    await waitFor(() => expect(update).toHaveBeenCalledTimes(1))
    expect(update.mock.calls[0][0].get('newLogo')).toBeNull()
  })

  it('removing the logo keeps the favicon that was picked', async () => {
    const user = userEvent.setup()
    const update = renderSaving(BASE)

    await user.upload(screen.getByLabelText('Logo', { exact: true }), png('logo.png'))
    await user.upload(screen.getByLabelText('Favicon', { exact: true }), png('favicon.png'))
    expect(
      within(screen.getByRole('list', { name: 'Nuevo favicon' })).getByRole('img', { name: 'Vista previa de favicon.png' }),
    ).toHaveClass('size-8', 'object-contain')
    expect(screen.getByText('Favicon nuevo, sin guardar.')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Quitar logo.png' }))

    expect(screen.getByLabelText('Favicon', { exact: true })).toHaveProperty('files.length', 1)
    expect(screen.getByRole('list', { name: 'Nuevo favicon' })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }))
    await waitFor(() => expect(update).toHaveBeenCalledTimes(1))
    const sent = update.mock.calls[0][0]
    expect(sent.get('newLogo')).toBeNull()
    expect((sent.get('newFavicon') as File).name).toBe('favicon.png')
  })

  it('says it replaces the saved logo and favicon', async () => {
    const user = userEvent.setup()
    renderSaving({ ...BASE, storeLogo: '/uploads/logos/actual.png', storeFavicon: '/uploads/favicons/actual.png' })

    await user.upload(screen.getByLabelText('Reemplazar logo'), png('logo.png'))
    await user.upload(screen.getByLabelText('Reemplazar favicon'), png('favicon.png'))

    expect(screen.getByText('Reemplaza al logo actual al guardar.')).toBeInTheDocument()
    expect(screen.getByText('Reemplaza al favicon actual al guardar.')).toBeInTheDocument()
    // El guardado sigue a la vista hasta guardar.
    expect(screen.getByRole('img', { name: 'Logo actual' })).toBeInTheDocument()
  })

  it('goes away once saved', async () => {
    const user = userEvent.setup()
    const update = renderSaving(BASE)

    await user.upload(screen.getByLabelText('Logo', { exact: true }), png('logo.png'))
    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }))

    await waitFor(() => expect(update).toHaveBeenCalledTimes(1))
    await waitFor(() => expect(screen.queryByRole('list', { name: 'Nuevo logo' })).not.toBeInTheDocument())
    expect(screen.getByLabelText('Logo', { exact: true })).toHaveProperty('files.length', 0)
  })
})

/**
 * Una vez elegido un ícono, el selector no tenía cómo volver a quedar en blanco. «Vaciar» borra el ícono, el título y la
 * descripción del beneficio, que deja de aparecer en la tienda al guardar.
 */
describe('StoreSettingsPage: vaciar un beneficio', () => {
  const FILLED: StoreSettingsDto = {
    ...BASE,
    benefit1Icon: 'truck',
    benefit1Title: 'Envío gratis',
    benefit1Description: 'En compras sobre $30.000',
  }

  it('is disabled on a benefit that is already empty', () => {
    renderWith(FILLED)

    expect(screen.getByRole('button', { name: 'Vaciar beneficio 1' })).toBeEnabled()
    expect(screen.getByRole('button', { name: 'Vaciar beneficio 2' })).toBeDisabled()
  })

  it('leaves the icon, title and description blank, and saves them empty', async () => {
    const user = userEvent.setup()
    const update = vi.fn<(data: FormData) => Promise<void>>().mockResolvedValue(undefined)
    useAdminStoreSettingsStore.setState({ settings: FILLED, loading: false, fetch: async () => {}, update })
    render(<StoreSettingsPage />)

    await user.click(screen.getByRole('button', { name: 'Vaciar beneficio 1' }))

    expect(screen.getByRole('combobox', { name: 'Beneficio 1: ícono' })).toHaveTextContent('Sin elegir (se ve ✔️)')
    expect(screen.getByLabelText('Beneficio 1: título')).toHaveValue('')
    expect(screen.getByLabelText('Beneficio 1: descripción')).toHaveValue('')
    expect(screen.getByRole('button', { name: 'Vaciar beneficio 1' })).toBeDisabled()

    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }))

    await waitFor(() => expect(update).toHaveBeenCalledTimes(1))
    const sent = update.mock.calls[0][0]
    expect(sent.get('benefit1Icon')).toBe('')
    expect(sent.get('benefit1Title')).toBe('')
    expect(sent.get('benefit1Description')).toBe('')
  })
})

/**
 * Etapa 4 por rubro. Los beneficios son promesas al comprador: los del rubro llenan el formulario, y la tienda los muestra
 * solo cuando el comerciante guarda.
 */
describe('StoreSettingsPage: beneficios sugeridos por el rubro', () => {
  const APPAREL: BusinessTypeDto = {
    ...NO_TYPE,
    businessType: 'APPAREL',
    benefits: [
      { icon: 'truck', title: 'Despacho a domicilio', description: 'Recibe tu compra donde estés' },
      { icon: 'refresh', title: 'Cambios de talla', description: 'Si no te quedó bien, la cambiamos' },
      { icon: 'shield-check', title: 'Compra segura', description: 'Tus datos y tu pago, protegidos' },
      { icon: 'chat', title: 'Te ayudamos a elegir', description: 'Escríbenos si dudas de tu talla' },
    ],
  }

  function titles() {
    return [1, 2, 3, 4].map((n) => (screen.getByLabelText(`Beneficio ${n}: título`) as HTMLInputElement).value)
  }

  it('fills only the empty ones, skips one the store already has, and saves nothing by itself', async () => {
    vi.mocked(adminApi.businessType.get).mockResolvedValue(APPAREL)
    const user = userEvent.setup()
    const update = vi.fn<(data: FormData) => Promise<void>>().mockResolvedValue(undefined)
    const own = { ...BASE, benefit2Icon: 'gift', benefit2Title: 'despacho a domicilio', benefit2Description: 'En Santiago' }
    useAdminStoreSettingsStore.setState({ settings: own, loading: false, fetch: async () => {}, update })
    render(<StoreSettingsPage />)

    const use = await screen.findByRole('button', { name: 'Usar los sugeridos' })
    await user.click(use)

    expect(titles()).toEqual(['Cambios de talla', 'despacho a domicilio', 'Compra segura', 'Te ayudamos a elegir'])
    expect(screen.getByRole('combobox', { name: 'Beneficio 1: ícono' })).toHaveTextContent('Flechas (cambios y devoluciones)')
    expect(screen.getByLabelText('Beneficio 2: descripción')).toHaveValue('En Santiago')
    expect(use).toBeDisabled()
    expect(update).not.toHaveBeenCalled()

    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }))
    await waitFor(() => expect(update).toHaveBeenCalledTimes(1))
    expect(update.mock.calls[0][0].get('benefit1Title')).toBe('Cambios de talla')
  })

  it('goes away with «Descartar cambios»', async () => {
    vi.mocked(adminApi.businessType.get).mockResolvedValue(APPAREL)
    const user = userEvent.setup()
    renderWith(BASE)

    await user.click(await screen.findByRole('button', { name: 'Usar los sugeridos' }))
    expect(titles()[0]).toBe('Despacho a domicilio')
    await user.click(screen.getByRole('button', { name: 'Descartar cambios' }))
    await user.click(await screen.findByRole('button', { name: 'Descartar' }))

    expect(titles()).toEqual(['', '', '', ''])
  })

  it('is not offered with «Otro», and the page still works if the type cannot be loaded', async () => {
    const { unmount } = renderWith(BASE)
    expect(await screen.findByRole('combobox', { name: 'Rubro de la tienda' })).toHaveTextContent('Otro')
    expect(screen.queryByRole('button', { name: 'Usar los sugeridos' })).not.toBeInTheDocument()
    unmount()

    vi.mocked(adminApi.businessType.get).mockRejectedValue(new Error('sin red'))
    renderWith(BASE)
    expect(await screen.findByLabelText('Nombre de la tienda')).toHaveValue('Tienda')
    expect(screen.queryByRole('combobox', { name: 'Rubro de la tienda' })).not.toBeInTheDocument()
  })
})
