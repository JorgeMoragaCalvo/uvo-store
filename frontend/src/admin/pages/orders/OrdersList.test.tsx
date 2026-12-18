import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import OrdersList from './OrdersList'
import adminApi from '@/admin/services/adminApi'
import type { AdminOrderSummary } from '@/admin/types/admin'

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
})
