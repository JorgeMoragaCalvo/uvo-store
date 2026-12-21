import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import ClosedDatesCard from './ClosedDatesCard'
import adminApi from '@/admin/services/adminApi'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: { shippingClosedDates: { list: vi.fn(), create: vi.fn(), delete: vi.fn() } },
}))

// V47. Feriados y vacaciones: valen para todos los métodos que piden el día.
describe('ClosedDatesCard', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('lista los días cerrados, agrega uno en orden y quita otro', async () => {
    vi.mocked(adminApi.shippingClosedDates.list).mockResolvedValue([{ id: 2, date: '2027-02-15' }])
    vi.mocked(adminApi.shippingClosedDates.create).mockResolvedValue({ id: 3, date: '2027-02-13' })
    vi.mocked(adminApi.shippingClosedDates.delete).mockResolvedValue(undefined)
    const user = userEvent.setup()
    render(<ClosedDatesCard />)

    const list = await screen.findByRole('list', { name: 'Días cerrados' })
    expect(within(list).getByText('lunes, 15 de febrero de 2027')).toBeInTheDocument()

    await user.type(screen.getByLabelText('Día'), '2027-02-13')
    await user.click(screen.getByRole('button', { name: 'Cerrar este día' }))

    expect(adminApi.shippingClosedDates.create).toHaveBeenCalledWith('2027-02-13')
    expect(await within(list).findAllByRole('listitem')).toHaveLength(2)
    expect(within(list).getAllByRole('listitem')[0]).toHaveTextContent('sábado, 13 de febrero de 2027')

    await user.click(screen.getByRole('button', { name: 'Quitar lunes, 15 de febrero de 2027' }))

    expect(adminApi.shippingClosedDates.delete).toHaveBeenCalledWith(2)
    await vi.waitFor(() => expect(within(list).getAllByRole('listitem')).toHaveLength(1))
  })

  it('sin días cerrados lo dice', async () => {
    vi.mocked(adminApi.shippingClosedDates.list).mockResolvedValue([])
    render(<ClosedDatesCard />)

    expect(await screen.findByText('No hay días cerrados desde hoy.')).toBeInTheDocument()
  })
})
