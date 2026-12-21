import type { ReactElement } from 'react'
import { beforeEach, describe, expect, it, vi, type Mock } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { toast } from 'sonner'
import BannerForm from './banners/BannerForm'
import CategoryForm from './categories/CategoryForm'
import CouponForm from './coupons/CouponForm'
import PaymentGateways from './payment-gateways/PaymentGateways'
import ProductForm from './products/ProductForm'
import RoleForm from './roles/RoleForm'
import GeneralSettings from './settings/GeneralSettings'
import StoreSettingsPage from './settings/StoreSettingsPage'
import MethodForm from './shipping/MethodForm'
import RateForm from './shipping/RateForm'
import ZoneForm from './shipping/ZoneForm'
import UserForm from './users/UserForm'
import adminApi from '@/admin/services/adminApi'
import { useAdminGeneralSettingsStore } from '@/admin/stores/useAdminGeneralSettingsStore'
import { useAdminPaymentGatewaysStore } from '@/admin/stores/useAdminPaymentGatewaysStore'
import { useAdminStoreSettingsStore } from '@/admin/stores/useAdminStoreSettingsStore'
import api from '@/services/api'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    banners: { getById: vi.fn() },
    categories: {
      getById: vi.fn(),
      list: vi.fn(() => Promise.resolve([])),
      posLink: vi.fn(() => Promise.resolve({ linked: false, canPublish: false, status: null, error: null })),
    },
    coupons: { getById: vi.fn() },
    products: {
      getById: vi.fn(),
      posOwnership: vi.fn(() => Promise.resolve({ lockedFields: [] })),
      pricing: vi.fn(() =>
        Promise.resolve({ regularPrice: 9990, onSale: false, salePrice: null, saleStartsAt: null, saleEndsAt: null }),
      ),
      specNames: vi.fn(() => Promise.resolve([])),
      specSuggestions: vi.fn(() => Promise.resolve([])),
    },
    brands: { list: vi.fn(() => Promise.resolve([])) },
    roles: { create: vi.fn(() => Promise.resolve({})), getById: vi.fn(), list: vi.fn(() => Promise.resolve([])), permissions: vi.fn(() => Promise.resolve({})) },
    shippingMethods: { getById: vi.fn(), list: vi.fn(() => Promise.resolve([])) },
    shippingCarriers: { available: vi.fn(() => Promise.resolve([])) },
    shippingRates: { getById: vi.fn() },
    shippingZones: { getById: vi.fn(), list: vi.fn(() => Promise.resolve([])) },
    users: { getById: vi.fn() },
    paymentGateways: { list: vi.fn(), availability: vi.fn(() => Promise.resolve([])) },
    bankTransfer: { get: vi.fn(() => new Promise(() => {})), institutions: vi.fn(() => new Promise(() => {})) },
    storeSettings: { get: vi.fn() },
    generalSettings: { get: vi.fn() },
    businessType: { get: vi.fn(() => new Promise(() => {})) },
  },
}))

vi.mock('@/services/api', () => ({
  default: {
    geo: { regions: vi.fn() },
    storeSettings: { get: vi.fn(() => Promise.resolve({ shippingEnabled: false })) },
    shipping: { methods: vi.fn(() => Promise.resolve([])) },
  },
}))

const REGIONS = [{ name: 'Metropolitana de Santiago', communes: ['Santiago'] }]

interface FormCase {
  name: string
  form: ReactElement
  getById: Mock
  record: object
  /** El campo que confirma que el registro llegó al formulario. */
  field: string
  value: string
  message: string
  back: string
}

const CASES: FormCase[] = [
  {
    name: 'Banner',
    form: <BannerForm />,
    getById: adminApi.banners.getById as Mock,
    record: { title: 'Verano', ctaNewTab: false, textPosition: 'left', textColor: 'light', overlayOpacity: 40, active: true, sortOrder: 0, image: null, mobileImage: null },
    field: 'Título',
    value: 'Verano',
    message: 'No se pudo cargar el banner.',
    back: 'Volver a los banners',
  },
  {
    name: 'Categoría',
    form: <CategoryForm />,
    getById: adminApi.categories.getById as Mock,
    record: { name: 'Poleras', parentId: null, active: true, sortOrder: 0, image: null, sizeGuideImage: null },
    field: 'Nombre',
    value: 'Poleras',
    message: 'No se pudo cargar la categoría.',
    back: 'Volver a las categorías',
  },
  {
    name: 'Cupón',
    form: <CouponForm />,
    getById: adminApi.coupons.getById as Mock,
    record: { code: 'VERANO', name: 'Cupón de verano', type: 'percentage', value: 10, startsAt: null, expiresAt: null, active: true },
    field: 'Nombre',
    value: 'Cupón de verano',
    message: 'No se pudo cargar el cupón.',
    back: 'Volver a los cupones',
  },
  {
    name: 'Producto',
    form: <ProductForm />,
    getById: adminApi.products.getById as Mock,
    record: { name: 'Crema facial', sku: 'CF-1', stock: 3, manageStock: true, active: true, featured: false, weight: null, pickupOnly: false, brand: null, category: null, specs: [], images: [], productType: 'simple', variations: [] },
    field: 'Nombre',
    value: 'Crema facial',
    message: 'No se pudo cargar el producto.',
    back: 'Volver a los productos',
  },
  {
    name: 'Rol',
    form: <RoleForm />,
    getById: adminApi.roles.getById as Mock,
    record: { name: 'Bodega', permissions: [] },
    field: 'Nombre',
    value: 'Bodega',
    message: 'No se pudo cargar el rol.',
    back: 'Volver a los roles',
  },
  {
    name: 'Método de envío',
    form: <MethodForm />,
    getById: adminApi.shippingMethods.getById as Mock,
    record: { name: 'Despacho', code: 'despacho', type: 'custom', hasApiIntegration: false, carrier: null, active: true, sortOrder: 0, deliveryDateEnabled: false, deliveryWeekdays: [], deliveryLeadDays: 1, deliveryCutoffTime: null, deliveryWindowDays: 30, credentialsSet: {} },
    field: 'Nombre',
    value: 'Despacho',
    message: 'No se pudo cargar el método.',
    back: 'Volver a los métodos de envío',
  },
  {
    name: 'Tarifa de envío',
    form: <RateForm />,
    getById: adminApi.shippingRates.getById as Mock,
    record: { methodId: 1, zoneId: 1, name: 'Despacho RM', rateType: 'flat', flatRate: 3990, active: true, sortOrder: 0 },
    field: 'Nombre',
    value: 'Despacho RM',
    message: 'No se pudo cargar la tarifa.',
    back: 'Volver a las tarifas de envío',
  },
  {
    name: 'Zona de envío',
    form: <ZoneForm />,
    getById: adminApi.shippingZones.getById as Mock,
    record: { name: 'Zona Centro', regions: [], communes: [], active: true, sortOrder: 0, unrecognized: [] },
    field: 'Nombre',
    value: 'Zona Centro',
    message: 'No se pudo cargar la zona.',
    back: 'Volver a las zonas de envío',
  },
  {
    name: 'Usuario',
    form: <UserForm />,
    getById: adminApi.users.getById as Mock,
    record: { name: 'Ana Rojas', email: 'ana@test.local', roles: [], active: true, avatar: null },
    field: 'Nombre',
    value: 'Ana Rojas',
    message: 'No se pudo cargar el usuario.',
    back: 'Volver a los usuarios',
  },
]

beforeEach(() => {
  vi.mocked(toast.error).mockClear()
  vi.mocked(api.geo.regions).mockReset().mockResolvedValue(REGIONS as never)
})

/** El formulario aparecía en blanco y con «Guardar» activo: guardarlo reemplazaba el registro por uno vacío. */
describe.each(CASES)('$name: el registro no carga', ({ form, getById, record, field, value, message, back }) => {
  function renderForm() {
    render(
      <MemoryRouter initialEntries={['/editar/5']}>
        <main tabIndex={-1}>
          <Routes>
            <Route path="/editar/:id" element={form} />
            <Route path="/admin/*" element={<p>La lista</p>} />
          </Routes>
        </main>
      </MemoryRouter>,
    )
  }

  it('no muestra el formulario, y «Reintentar» lo abre con sus datos', async () => {
    getById.mockReset().mockRejectedValueOnce({ message: 'timeout' }).mockResolvedValue(record)
    renderForm()

    expect(await screen.findByText(message)).toBeInTheDocument()
    expect(toast.error).toHaveBeenCalled()
    expect(screen.queryByRole('button', { name: 'Guardar' })).not.toBeInTheDocument()
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()

    await userEvent.setup().click(screen.getByRole('button', { name: 'Reintentar' }))

    expect(await screen.findByLabelText(field, { exact: true })).toHaveValue(value)
    expect(screen.getByRole('button', { name: 'Guardar' })).toBeEnabled()
    expect(screen.queryByText(message)).not.toBeInTheDocument()
  })

  it('deja volver a la lista', async () => {
    getById.mockReset().mockRejectedValue({ message: 'timeout' })
    renderForm()

    await userEvent.setup().click(await screen.findByRole('button', { name: back }))

    expect(screen.getByText('La lista')).toBeInTheDocument()
  })
})

// Sin el catálogo no hay región que elegir, y no se puede crear la zona.
it('Zona nueva: si el catálogo de regiones no carga, lo dice y deja reintentar', async () => {
  vi.mocked(api.geo.regions).mockReset().mockRejectedValueOnce({ message: 'timeout' }).mockResolvedValue(REGIONS as never)
  render(
    <MemoryRouter>
      <ZoneForm />
    </MemoryRouter>,
  )

  expect(await screen.findByText('No se pudo cargar el catálogo de regiones.')).toBeInTheDocument()
  await userEvent.setup().click(screen.getByRole('button', { name: 'Reintentar' }))

  expect(await screen.findByText('Metropolitana de Santiago')).toBeInTheDocument()
})

// Decía «No hay permisos disponibles». Lo escrito en el formulario se conserva al reintentar.
it('Rol: si los permisos no cargan, lo dice y deja reintentar', async () => {
  vi.mocked(adminApi.roles.permissions)
    .mockRejectedValueOnce({ message: 'timeout' })
    .mockResolvedValueOnce({ productos: [{ id: 1, name: 'products.view' }] } as never)
  const user = userEvent.setup()
  render(
    <MemoryRouter>
      <RoleForm />
    </MemoryRouter>,
  )

  expect(await screen.findByText('No se pudieron cargar los permisos.')).toBeInTheDocument()
  expect(screen.queryByText('No hay permisos disponibles.')).not.toBeInTheDocument()
  await user.type(screen.getByLabelText('Nombre'), 'Bodega')
  await user.click(screen.getByRole('button', { name: 'Reintentar' }))

  expect(await screen.findByRole('switch', { name: 'products.view' })).toBeInTheDocument()
  expect(screen.getByLabelText('Nombre')).toHaveValue('Bodega')
  // El botón está dentro del formulario: sin su tipo, también lo guardaba.
  expect(adminApi.roles.create).not.toHaveBeenCalled()
})

// Aparecían apagadas: «Guardar» apagaba la que estaba cobrando.
it('Pasarelas de pago: si no cargan, no se muestran apagadas', async () => {
  useAdminPaymentGatewaysStore.setState({ configs: [], availability: [], loading: false })
  vi.mocked(adminApi.paymentGateways.list)
    .mockReset()
    .mockRejectedValueOnce({ message: 'timeout' })
    .mockResolvedValue([{ id: 1, gateway: 'WEBPAY', enabled: true, credentialsSet: { childCommerceCode: true } }])
  render(<PaymentGateways />)

  expect(await screen.findByText('No se pudieron cargar las pasarelas de pago.')).toBeInTheDocument()
  expect(screen.queryByRole('switch')).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Guardar' })).not.toBeInTheDocument()

  await userEvent.setup().click(screen.getByRole('button', { name: 'Reintentar' }))

  expect((await screen.findAllByRole('switch'))[0]).toBeChecked()
})

// Se quedaban en «Cargando…» para siempre.
describe.each([
  {
    name: 'Config. de tienda',
    page: <StoreSettingsPage />,
    get: adminApi.storeSettings.get as Mock,
    reset: () => useAdminStoreSettingsStore.setState({ settings: null, loading: false }),
    message: 'No se pudo cargar la configuración de la tienda.',
  },
  {
    name: 'Config. general',
    page: <GeneralSettings />,
    get: adminApi.generalSettings.get as Mock,
    reset: () => useAdminGeneralSettingsStore.setState({ settings: null, loading: false }),
    message: 'No se pudo cargar la configuración.',
  },
])('$name: no carga', ({ page, get, reset, message }) => {
  it('lo dice, y «Reintentar» vuelve a pedirla', async () => {
    reset()
    get.mockReset().mockRejectedValueOnce({ message: 'timeout' }).mockReturnValue(new Promise(() => {}))
    render(<MemoryRouter>{page}</MemoryRouter>)

    expect(await screen.findByText(message)).toBeInTheDocument()
    expect(screen.queryByText('Cargando…')).not.toBeInTheDocument()

    await userEvent.setup().click(screen.getByRole('button', { name: 'Reintentar' }))

    expect(screen.getByText('Cargando…')).toBeInTheDocument()
    expect(get).toHaveBeenCalledTimes(2)
  })
})
