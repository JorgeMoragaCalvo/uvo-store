import type { ReactElement } from 'react'
import { beforeAll, beforeEach, describe, expect, it, vi, type Mock } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent, { type UserEvent } from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { toast } from 'sonner'
import AttributesPage from './attributes/AttributesPage'
import BannersList from './banners/BannersList'
import BrandsPage from './brands/BrandsPage'
import CategoriesList from './categories/CategoriesList'
import CouponsList from './coupons/CouponsList'
import CustomersList from './customers/CustomersList'
import OrdersList from './orders/OrdersList'
import OutboxFailures from './outbox/OutboxFailures'
import ProductsList from './products/ProductsList'
import FiltersPage from './filters/FiltersPage'
import RolesList from './roles/RolesList'
import ClosedDatesCard from './shipping/ClosedDatesCard'
import MethodsList from './shipping/MethodsList'
import RatesList from './shipping/RatesList'
import ZonesList from './shipping/ZonesList'
import UsersList from './users/UsersList'
import adminApi from '@/admin/services/adminApi'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    products: { list: vi.fn(), posSyncStatus: vi.fn(() => Promise.resolve([])) },
    customers: { list: vi.fn(), stats: vi.fn() },
    orders: { list: vi.fn() },
    users: { list: vi.fn() },
    coupons: { list: vi.fn() },
    shippingZones: { list: vi.fn() },
    shippingMethods: { list: vi.fn() },
    shippingRates: { list: vi.fn() },
    categories: { list: vi.fn() },
    outbox: { failed: vi.fn() },
    banners: { list: vi.fn() },
    attributes: { list: vi.fn() },
    brands: { list: vi.fn() },
    specFilters: { list: vi.fn() },
    roles: { list: vi.fn() },
    shippingClosedDates: { list: vi.fn(() => Promise.resolve([])) },
  },
}))

const CREATED = '2026-12-01T00:00:00Z'
// Tres páginas, para ver que los números de la consulta anterior tampoco quedan.
const page = (item: object) => ({ content: [item], totalElements: 41, totalPages: 3, number: 0, size: 20 })
const search = (name: string) => (user: UserEvent) => user.type(screen.getByRole('textbox', { name }), 'x')

interface ListCase {
  name: string
  list: ReactElement
  request: Mock
  answer: unknown
  row: string
  /** Lo que hace la persona para pedir otra cosa. */
  change: (user: UserEvent) => Promise<void>
  message: string
}

const CASES: ListCase[] = [
  {
    name: 'Productos',
    list: <ProductsList />,
    request: adminApi.products.list as Mock,
    answer: page({ id: 1, name: 'Crema facial', sku: 'CF-1', formattedPrice: '$9.990', active: true, brand: null }),
    row: 'Crema facial',
    change: search('Buscar productos'),
    message: 'No se pudieron cargar los productos.',
  },
  {
    name: 'Clientes',
    list: <CustomersList />,
    request: adminApi.customers.list as Mock,
    answer: page({ id: 1, email: 'ana@test.local', firstName: 'Ana', lastName: 'Rojas', accountStatus: 'ACTIVE', ordersCount: 1, createdAt: CREATED }),
    row: 'ana@test.local',
    change: search('Buscar clientes'),
    message: 'No se pudieron cargar los clientes.',
  },
  {
    name: 'Órdenes',
    list: <OrdersList />,
    request: adminApi.orders.list as Mock,
    answer: page({ id: 1, orderNumber: 'ORD-1', customerFirstName: 'Ana', customerLastName: 'Rojas', status: 'PENDING', paymentStatus: 'PENDING', total: 1000, createdAt: CREATED, deliveryDate: null }),
    row: 'ORD-1',
    change: (user) => user.click(screen.getByRole('tab', { name: 'Pagadas' })),
    message: 'No se pudieron cargar las órdenes.',
  },
  {
    name: 'Usuarios',
    list: <UsersList />,
    request: adminApi.users.list as Mock,
    answer: page({ id: 1, name: 'Ana Rojas', email: 'ana@test.local', active: true, roles: [], createdAt: CREATED }),
    row: 'ana@test.local',
    change: search('Buscar usuarios'),
    message: 'No se pudieron cargar los usuarios.',
  },
  {
    name: 'Cupones',
    list: <CouponsList />,
    request: adminApi.coupons.list as Mock,
    answer: page({ id: 1, code: 'VERANO', name: 'Verano', type: 'percentage', value: 10, timesUsed: 0, usageLimit: null, expiresAt: null, active: true }),
    row: 'VERANO',
    change: search('Buscar cupones'),
    message: 'No se pudieron cargar los cupones.',
  },
  {
    name: 'Zonas de envío',
    list: <ZonesList />,
    request: adminApi.shippingZones.list as Mock,
    answer: [{ id: 1, name: 'Zona Centro', description: null, regions: [], communes: [], active: true, sortOrder: 0, unrecognized: [] }],
    row: 'Zona Centro',
    change: search('Buscar zonas'),
    message: 'No se pudieron cargar las zonas.',
  },
  {
    name: 'Tarifas de envío',
    list: <RatesList />,
    request: adminApi.shippingRates.list as Mock,
    answer: [{ id: 1, name: 'Tarifa centro', methodName: 'Courier', zoneName: 'Centro', rateType: 'flat', flatRate: 3000, active: true }],
    row: 'Tarifa centro',
    change: async (user) => {
      await user.click(screen.getByRole('combobox', { name: 'Filtrar por método' }))
      await user.click(within(await screen.findByRole('listbox')).getByRole('option', { name: 'Courier' }))
    },
    message: 'No se pudieron cargar las tarifas.',
  },
  {
    name: 'Categorías',
    list: <CategoriesList />,
    request: adminApi.categories.list as Mock,
    answer: [{ id: 1, name: 'Temporada', image: null, parent: null, productsCount: 0, active: true }],
    row: 'Temporada',
    change: (user) => user.click(screen.getByRole('button', { name: 'Ver descontinuadas' })),
    message: 'No se pudieron cargar las categorías.',
  },
  {
    name: 'Envíos fallidos',
    list: <OutboxFailures />,
    request: adminApi.outbox.failed as Mock,
    answer: page({ id: 1, type: 'ORDER_CONFIRMATION_EMAIL', orderId: 1, orderNumber: 'ORD-1', attempts: 1, lastError: null, updatedAt: null }),
    row: 'ORD-1',
    change: (user) => user.click(screen.getByRole('button', { name: 'Siguiente' })),
    message: 'No se pudieron cargar los envíos fallidos.',
  },
]

/**
 * Si la consulta fallaba, salía el aviso y quedaban las filas de antes: se leían como el resultado de lo recién pedido.
 * «No hay productos» tampoco sirve, porque no se sabe.
 */
describe.each(CASES)('$name: la consulta falla', ({ list, request, answer, row, change, message }) => {
  beforeAll(() => {
    // El Select de Radix usa estas APIs del puntero y del scroll, que jsdom no implementa.
    Element.prototype.hasPointerCapture ??= () => false
    Element.prototype.releasePointerCapture ??= () => {}
    Element.prototype.scrollIntoView ??= () => {}
  })

  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.customers.stats).mockResolvedValue({ totalCustomers: 0, withOrders: 0, newThisMonth: 0 })
    vi.mocked(adminApi.shippingMethods.list).mockResolvedValue([{ id: 2, name: 'Courier' }] as never)
    vi.mocked(adminApi.shippingZones.list).mockResolvedValue([])
  })

  it('no deja las filas anteriores, lo dice, y «Reintentar» pide lo mismo', async () => {
    request.mockReset().mockResolvedValueOnce(answer)
    const user = userEvent.setup()
    render(
      <MemoryRouter>
        <main tabIndex={-1}>{list}</main>
      </MemoryRouter>,
    )
    expect(await screen.findByText(row)).toBeInTheDocument()

    request.mockRejectedValue({ message: 'timeout' })
    await change(user)

    expect(await screen.findByText(message)).toBeInTheDocument()
    expect(toast.error).toHaveBeenCalled()
    expect(screen.queryByText(row)).not.toBeInTheDocument()
    expect(screen.queryByText(/resultados/)).not.toBeInTheDocument()
    expect(screen.queryByText(/^No hay/)).not.toBeInTheDocument()

    const asked = request.mock.lastCall
    request.mockResolvedValue(answer)
    await user.click(screen.getByRole('button', { name: 'Reintentar' }))

    expect(await screen.findByText(row)).toBeInTheDocument()
    expect(request.mock.lastCall).toEqual(asked)
    expect(screen.queryByText(message)).not.toBeInTheDocument()
    // El botón ya no existe: el foco queda en el contenido, no al principio de la página.
    expect(screen.getByRole('main')).toHaveFocus()
  })
})

// Decían «No hay banners», «Todavía no hay marcas»… cuando en realidad no habían cargado.
describe.each([
  {
    name: 'Banners',
    list: <BannersList />,
    request: adminApi.banners.list as Mock,
    answer: [{ id: 1, title: 'Verano', image: null, active: true, sortOrder: 0 }],
    row: 'Verano',
    empty: 'No hay banners.',
    message: 'No se pudieron cargar los banners.',
  },
  {
    name: 'Roles',
    list: <RolesList />,
    request: adminApi.roles.list as Mock,
    answer: [{ id: 1, name: 'Bodega', permissions: [] }],
    row: 'Bodega',
    empty: 'No hay roles.',
    message: 'No se pudieron cargar los roles.',
  },
  {
    name: 'Métodos de envío',
    list: <MethodsList />,
    request: adminApi.shippingMethods.list as Mock,
    answer: [{ id: 1, name: 'Despacho', code: 'despacho', type: 'custom', active: true, credentialsSet: {} }],
    row: 'Despacho',
    empty: 'No hay métodos de envío.',
    message: 'No se pudieron cargar los métodos de envío.',
  },
  {
    name: 'Atributos',
    list: <AttributesPage />,
    request: adminApi.attributes.list as Mock,
    answer: [{ id: 1, name: 'Talla', slug: 'talla', type: 'button', values: [] }],
    row: 'Talla',
    empty: /Todavía no hay atributos/,
    message: 'No se pudieron cargar los atributos.',
  },
  {
    name: 'Marcas',
    list: <BrandsPage />,
    request: adminApi.brands.list as Mock,
    answer: [{ id: 1, name: 'Adidas', slug: 'adidas', productsCount: 3 }],
    row: 'Adidas',
    empty: /Todavía no hay marcas/,
    message: 'No se pudieron cargar las marcas.',
  },
  {
    name: 'Filtros',
    list: <FiltersPage />,
    request: adminApi.specFilters.list as Mock,
    answer: [{ key: 'material', name: 'Material', productsCount: 4, valuesCount: 2, enabled: true }],
    row: 'Material',
    empty: /Todavía no hay características/,
    message: 'No se pudieron cargar los filtros.',
  },
  {
    name: 'Días sin entregas',
    list: <ClosedDatesCard />,
    request: adminApi.shippingClosedDates.list as Mock,
    answer: [{ id: 2, date: '2027-02-15' }],
    row: 'lunes, 15 de febrero de 2027',
    empty: 'No hay días cerrados desde hoy.',
    message: 'No se pudieron cargar los días sin entregas.',
  },
])('$name: no carga', ({ list, request, answer, row, empty, message }) => {
  it('no dice que no hay, y «Reintentar» los trae', async () => {
    vi.mocked(toast.error).mockClear()
    request.mockReset().mockRejectedValueOnce({ message: 'timeout' }).mockResolvedValue(answer)
    render(<MemoryRouter>{list}</MemoryRouter>)

    expect(await screen.findByText(message)).toBeInTheDocument()
    expect(toast.error).toHaveBeenCalled()
    expect(screen.queryByText(empty)).not.toBeInTheDocument()
    expect(screen.queryByText('Cargando…')).not.toBeInTheDocument()

    await userEvent.setup().click(screen.getByRole('button', { name: 'Reintentar' }))

    expect(await screen.findByText(row)).toBeInTheDocument()
    expect(screen.queryByText(message)).not.toBeInTheDocument()
  })
})
