import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Link, MemoryRouter, Route, Routes } from 'react-router-dom'
import { toast } from 'sonner'
import CustomerDetail from './CustomerDetail'
import adminApi from '@/admin/services/adminApi'
import { useAdminCustomersStore } from '@/admin/stores/useAdminCustomersStore'
import type { AdminCustomerDetailDto, AdminOrderSummary } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: { customers: { getById: vi.fn(), getOrders: vi.fn() } },
}))

function customer(id: number, firstName: string): AdminCustomerDetailDto {
  return {
    id,
    email: `${id}@test.local`,
    firstName,
    lastName: 'Rojas',
    phone: null,
    accountStatus: 'ACTIVE',
    addresses: [],
    stats: { totalOrders: 1, totalSpent: 1000, averageOrder: 1000, completedOrders: 1 },
    createdAt: '2026-01-01T00:00:00Z',
  }
}

const orderOf = (customerId: number) =>
  ({ id: customerId, orderNumber: `ORD-DE-${customerId}`, status: 'PENDING', total: 1000, createdAt: '2026-12-01T00:00:00Z' }) as AdminOrderSummary
const page = (content: AdminOrderSummary[]) => ({ content, totalElements: content.length, totalPages: 1, number: 0, size: 20 })

interface Pending {
  resolve: (detail: AdminCustomerDetailDto) => void
  reject: (error: unknown) => void
}

/** Abrir un cliente, volver y abrir otro enseguida: la ficha muestra solo al cliente de la dirección, con sus órdenes. */
describe('CustomerDetail: pasar de un cliente a otro', () => {
  const ana = customer(1, 'Ana')
  const berta = customer(2, 'Berta')

  beforeEach(() => {
    vi.clearAllMocks()
    useAdminCustomersStore.setState({ detail: null, detailLoading: false, orders: null, ordersLoading: false })
    vi.mocked(adminApi.customers.getOrders).mockImplementation(async (id) => page([orderOf(id)]))
  })

  /** Abre a Ana y enseguida a Berta. Las fichas quedan pendientes: cada prueba decide cuál se responde primero. */
  async function openTwo(beforeLeaving?: (requests: Pending[]) => Promise<void>) {
    const requests: Pending[] = []
    vi.mocked(adminApi.customers.getById).mockImplementation(
      () => new Promise((resolve, reject) => requests.push({ resolve, reject })),
    )
    render(
      <MemoryRouter initialEntries={['/admin/customers/1']}>
        <Link to="/admin/customers/2">Abrir la otra</Link>
        <Routes>
          <Route path="/admin/customers/:id" element={<CustomerDetail />} />
        </Routes>
      </MemoryRouter>,
    )
    await beforeLeaving?.(requests)
    await userEvent.setup().click(screen.getByRole('link', { name: 'Abrir la otra' }))
    return requests
  }

  async function openAna(requests: Pending[]) {
    await act(async () => requests[0].resolve(ana))
    expect(screen.getByRole('heading', { name: 'Ana Rojas' })).toBeInTheDocument()
    expect(await screen.findByText('ORD-DE-1')).toBeInTheDocument()
  }

  it('conserva la última aunque la anterior responda después', async () => {
    const requests = await openTwo()

    await act(async () => requests[1].resolve(berta))
    expect(screen.getByRole('heading', { name: 'Berta Rojas' })).toBeInTheDocument()
    await act(async () => requests[0].resolve(ana))

    expect(screen.getByRole('heading', { name: 'Berta Rojas' })).toBeInTheDocument()
  })

  it('no muestra la anterior mientras carga la última, ni si la última falla', async () => {
    const requests = await openTwo(openAna)
    expect(screen.queryByRole('heading', { name: 'Ana Rojas' })).not.toBeInTheDocument()

    await act(async () => requests[1].reject({ message: 'timeout' }))

    expect(toast.error).toHaveBeenCalledWith('No se pudo cargar el cliente')
    expect(screen.queryByRole('heading', { name: 'Ana Rojas' })).not.toBeInTheDocument()
  })

  it('no muestra las órdenes de la anterior si las de la última fallan', async () => {
    const requests = await openTwo(openAna)
    vi.mocked(adminApi.customers.getOrders).mockRejectedValue({ message: 'timeout' })

    await act(async () => requests[1].resolve(berta))

    expect(toast.error).toHaveBeenCalledWith('No se pudo cargar el historial de compras')
    expect(screen.queryByText('ORD-DE-1')).not.toBeInTheDocument()
  })

  it('un cambio en la anterior que termina tarde no la trae de vuelta', async () => {
    const requests = await openTwo(async (pending) => {
      await openAna(pending)
      void useAdminCustomersStore.getState().refreshDetail()
    })
    // 0: Ana; 1: el refresco de Ana; 2: Berta.
    await act(async () => requests[2].resolve(berta))
    await act(async () => requests[1].resolve(ana))

    expect(screen.getByRole('heading', { name: 'Berta Rojas' })).toBeInTheDocument()
  })
})

describe('CustomerDetail: algo no carga', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    useAdminCustomersStore.setState({ detail: null, detailLoading: false, orders: null, ordersLoading: false })
  })

  function renderCustomer() {
    render(
      <MemoryRouter initialEntries={['/admin/customers/1']}>
        <Routes>
          <Route path="/admin/customers" element={<p>Lista de clientes</p>} />
          <Route path="/admin/customers/:id" element={<CustomerDetail />} />
        </Routes>
      </MemoryRouter>,
    )
  }

  it('la ficha lo dice en la página, y deja reintentar o volver', async () => {
    vi.mocked(adminApi.customers.getById).mockRejectedValueOnce({ message: 'timeout' }).mockResolvedValue(customer(1, 'Ana'))
    vi.mocked(adminApi.customers.getOrders).mockResolvedValue(page([orderOf(1)]))
    const user = userEvent.setup()
    renderCustomer()

    expect(await screen.findByText('No se pudo cargar el cliente.')).toBeInTheDocument()
    expect(screen.queryByText('Cargando…')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Volver a los clientes' })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByRole('heading', { name: 'Ana Rojas' })).toBeInTheDocument()
  })

  it('una página del historial que falla no deja las órdenes de la anterior', async () => {
    vi.mocked(adminApi.customers.getById).mockResolvedValue(customer(1, 'Ana'))
    vi.mocked(adminApi.customers.getOrders)
      .mockResolvedValueOnce({ ...page([orderOf(1)]), totalElements: 41, totalPages: 3 })
      .mockRejectedValueOnce({ message: 'timeout' })
      .mockResolvedValue({ ...page([orderOf(2)]), totalElements: 41, totalPages: 3 })
    const user = userEvent.setup()
    renderCustomer()
    expect(await screen.findByText('ORD-DE-1')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Siguiente' }))
    expect(await screen.findByText('No se pudo cargar el historial de compras.')).toBeInTheDocument()
    expect(screen.queryByText('ORD-DE-1')).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByText('ORD-DE-2')).toBeInTheDocument()
    expect(adminApi.customers.getOrders).toHaveBeenLastCalledWith(1, 2)
  })
})
