import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import { toast } from 'sonner'
import PaymentMethodsReportTab from './PaymentMethodsReportTab'
import adminApi from '@/admin/services/adminApi'
import type { PaymentMethodDetailDto, PaymentMethodsSummaryDto, PaymentStatusDistributionDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: { reports: { paymentMethods: { summary: vi.fn(), list: vi.fn(), statusDistribution: vi.fn() }, exportCsv: vi.fn() } },
}))

const NOVEMBER = { startDate: '2026-11-01', endDate: '2026-11-30' }
const DECEMBER = { startDate: '2026-12-01', endDate: '2026-12-31' }

const summary = (totalOrders: number): PaymentMethodsSummaryDto => ({
  totalOrders,
  totalRevenue: 0,
  totalPaid: 0,
  totalPending: 0,
  totalFailed: 0,
})
const detail = (paymentMethod: string): PaymentMethodDetailDto => ({
  paymentMethod,
  ordersCount: 1,
  totalRevenue: 1000,
  paidOrders: 1,
  pendingOrders: 0,
  failedOrders: 0,
  averageOrderValue: 1000,
  successRate: 1,
})
const status = (paymentStatus: string, count: number): PaymentStatusDistributionDto => ({ paymentStatus, count, totalAmount: 1000 })

interface Pending<T> {
  resolve: (data: T) => void
  reject: (error: unknown) => void
}

/** Las consultas quedan pendientes: cada prueba decide cuál se responde primero. */
function hold<T>() {
  const requests: Pending<T>[] = []
  return { requests, answer: () => new Promise<T>((resolve, reject) => requests.push({ resolve, reject })) }
}

/** Noviembre y enseguida diciembre, sin que ninguna consulta haya respondido. */
function changePeriod() {
  const totals = hold<PaymentMethodsSummaryDto>()
  const details = hold<PaymentMethodDetailDto[]>()
  const statuses = hold<PaymentStatusDistributionDto[]>()
  vi.mocked(adminApi.reports.paymentMethods.summary).mockImplementation(totals.answer)
  vi.mocked(adminApi.reports.paymentMethods.list).mockImplementation(details.answer)
  vi.mocked(adminApi.reports.paymentMethods.statusDistribution).mockImplementation(statuses.answer)
  const { rerender } = render(<PaymentMethodsReportTab dateRange={NOVEMBER} />)
  rerender(<PaymentMethodsReportTab dateRange={DECEMBER} />)
  return { rerender, totals: totals.requests, details: details.requests, statuses: statuses.requests }
}

/** Las respuestas pueden llegar en otro orden: el reporte muestra siempre el último período elegido. */
describe('PaymentMethodsReportTab', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('conserva las cifras del último período aunque el anterior responda después', async () => {
    const { totals, details, statuses } = changePeriod()

    await act(async () => {
      totals[1].resolve(summary(1212))
      details[1].resolve([detail('WEBPAY')])
      statuses[1].resolve([status('PAID', 12)])
    })
    await act(async () => {
      totals[0].resolve(summary(1111))
      details[0].resolve([detail('MANUAL')])
      statuses[0].resolve([status('PENDING', 11)])
    })

    expect(screen.getByText('1212')).toBeInTheDocument()
    expect(screen.queryByText('1111')).not.toBeInTheDocument()
    expect(screen.getByText('WEBPAY')).toBeInTheDocument()
    expect(screen.queryByText('MANUAL')).not.toBeInTheDocument()
    expect(screen.getByRole('img', { name: 'Distribución por estado de pago: PAID, 12' })).toBeInTheDocument()
  })

  it('ignora los errores del período anterior, pero avisa los del último', async () => {
    const { totals, details, statuses } = changePeriod()

    await act(async () => totals[1].resolve(summary(1212)))
    await act(async () => [totals, details, statuses].forEach((requests) => requests[0].reject({ message: 'timeout' })))
    expect(toast.error).not.toHaveBeenCalled()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByText('1212')).toBeInTheDocument()

    await act(async () => [details, statuses].forEach((requests) => requests[1].reject({ message: 'timeout' })))
    expect(vi.mocked(toast.error).mock.calls.map(([message]) => message)).toEqual([
      'No se pudo cargar el detalle por método',
      'No se pudo cargar la distribución por estado',
    ])
  })

  // Quedaban las filas del período anterior bajo las fechas nuevas. «Sin datos» tampoco sirve: parecería que no se vendió.
  it('si una tabla no carga, se vacía y lo dice', async () => {
    const { rerender, details, statuses } = changePeriod()
    vi.mocked(adminApi.reports.paymentMethods.summary).mockResolvedValue(summary(0))
    await act(async () => {
      details[1].resolve([detail('WEBPAY')])
      statuses[1].resolve([status('PAID', 12)])
    })
    expect(screen.getByText('WEBPAY')).toBeInTheDocument()
    vi.mocked(adminApi.reports.paymentMethods.list).mockRejectedValue({ message: 'timeout' })
    vi.mocked(adminApi.reports.paymentMethods.statusDistribution).mockRejectedValue({ message: 'timeout' })

    rerender(<PaymentMethodsReportTab dateRange={NOVEMBER} />)

    expect(await screen.findAllByText('No se pudo cargar. Cambia las fechas o recarga la página.')).toHaveLength(2)
    expect(screen.queryByText('WEBPAY')).not.toBeInTheDocument()
    expect(screen.queryByText('Sin datos.')).not.toBeInTheDocument()
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
  })
})
