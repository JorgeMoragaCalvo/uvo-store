import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { toast } from 'sonner'
import OrdersList from './OrdersList'
import adminApi from '@/admin/services/adminApi'
import { useAdminOrdersStore } from '@/admin/stores/useAdminOrdersStore'
import type { AdminOrderSummary } from '@/admin/types/admin'
import type { Page } from '@/types/api'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({ default: { orders: { list: vi.fn() } } }))

const order: AdminOrderSummary = {
  id: 7,
  orderNumber: 'ORD-7',
  customerEmail: 'ana@test.local',
  customerFirstName: 'Ana',
  customerLastName: 'Rojas',
  status: 'PROCESSING',
  paymentStatus: 'PAID',
  fulfillmentStatus: 'UNFULFILLED',
  total: 11900,
  itemsCount: 1,
  createdAt: '2026-12-18T12:00:00Z',
  stockShortage: false,
  deliveryDate: '2027-02-13',
}

function renderList() {
  return render(
    <MemoryRouter>
      <OrdersList />
    </MemoryRouter>,
  )
}

describe('OrdersList', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    useAdminOrdersStore.setState({ data: null, loading: false })
    vi.mocked(adminApi.orders.list).mockResolvedValue({ content: [order], totalElements: 1, totalPages: 1, number: 0, size: 20 })
  })

  // Antes la pestaña activa decía controlar un panel (aria-controls) que no existía: axe lo marcaba como crítico.
  it('la pestaña activa controla el panel con la lista, y el panel sigue a la pestaña elegida', async () => {
    const user = userEvent.setup()
    renderList()

    const all = screen.getByRole('tab', { name: 'Todas' })
    const panel = screen.getByRole('tabpanel', { name: 'Todas' })
    expect(all).toHaveAttribute('aria-controls', panel.id)
    expect(await within(panel).findByRole('link', { name: 'ORD-7' })).toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: 'Pendientes' }))

    const pending = screen.getByRole('tab', { name: 'Pendientes' })
    expect(pending).toHaveAttribute('aria-selected', 'true')
    expect(pending).toHaveAttribute('aria-controls', screen.getByRole('tabpanel', { name: 'Pendientes' }).id)
    expect(adminApi.orders.list).toHaveBeenLastCalledWith(expect.objectContaining({ tab: 'pending', page: 1 }))
  })

  // V47.
  it('muestra el día de entrega y filtra por él', async () => {
    const user = userEvent.setup()
    renderList()

    expect(await screen.findByText('sábado, 13 de febrero')).toBeInTheDocument()

    await user.type(screen.getByLabelText('Día de entrega o retiro'), '2027-02-13')

    expect(adminApi.orders.list).toHaveBeenLastCalledWith(expect.objectContaining({ deliveryDate: '2027-02-13', page: 1 }))
    await user.click(screen.getByRole('button', { name: 'Todos los días' }))
    expect(adminApi.orders.list).toHaveBeenLastCalledWith(expect.objectContaining({ deliveryDate: undefined }))
  })

  // Las respuestas pueden llegar en otro orden: la de la pestaña anterior pisaba la de la elegida.
  it('muestra las órdenes de la última pestaña elegida aunque la respuesta anterior llegue después', async () => {
    const requests: { tab?: string; resolve: (data: Page<AdminOrderSummary>) => void; reject: (error: unknown) => void }[] = []
    vi.mocked(adminApi.orders.list).mockImplementation(
      (params) => new Promise((resolve, reject) => requests.push({ tab: params.tab, resolve, reject })),
    )
    const page = (content: AdminOrderSummary[]) => ({ content, totalElements: content.length, totalPages: 1, number: 0, size: 20 })
    const user = userEvent.setup()
    renderList()
    await user.click(screen.getByRole('tab', { name: 'Pagadas' }))
    await user.click(screen.getByRole('tab', { name: 'Pendientes' }))
    expect(requests.map((request) => request.tab)).toEqual(['all', 'paid', 'pending'])

    await act(async () => requests[0].reject({ message: 'timeout' }))
    expect(toast.error).not.toHaveBeenCalled()
    await act(async () => requests[2].resolve(page([{ ...order, id: 8, orderNumber: 'ORD-8' }])))
    expect(await screen.findByRole('link', { name: 'ORD-8' })).toBeInTheDocument()
    await act(async () => requests[1].resolve(page([order])))

    expect(screen.getByRole('link', { name: 'ORD-8' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'ORD-7' })).not.toBeInTheDocument()
  })
})
