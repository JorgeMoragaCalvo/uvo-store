import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import { toast } from 'sonner'
import SalesReportTab from './SalesReportTab'
import adminApi from '@/admin/services/adminApi'
import type { PaymentMethodRevenueDto, SalesByDayDto, SalesSummaryDto, TopProductDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    reports: { sales: { summary: vi.fn(), byDay: vi.fn(), topProducts: vi.fn(), byPaymentMethod: vi.fn() }, exportCsv: vi.fn() },
  },
}))

const NOVEMBER = { startDate: '2026-11-01', endDate: '2026-11-30' }
const DECEMBER = { startDate: '2026-12-01', endDate: '2026-12-31' }

const summary = (totalOrders: number): SalesSummaryDto => ({
  totalOrders,
  totalRevenue: 0,
  grossRevenue: 0,
  refundedAmount: 0,
  totalItems: 0,
  averageOrderValue: 0,
  paidOrders: 0,
  pendingOrders: 0,
  failedOrders: 0,
})
const day = (date: string): SalesByDayDto => ({ date, ordersCount: 1, revenue: 1000, paidOrders: 1 })
const product = (id: number, name: string): TopProductDto => ({ id, name, totalQuantity: 1, totalRevenue: 1000, ordersCount: 1 })
const method = (paymentMethod: string): PaymentMethodRevenueDto => ({ paymentMethod, ordersCount: 1, totalRevenue: 1000 })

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
  const totals = hold<SalesSummaryDto>()
  const days = hold<SalesByDayDto[]>()
  const products = hold<TopProductDto[]>()
  const methods = hold<PaymentMethodRevenueDto[]>()
  vi.mocked(adminApi.reports.sales.summary).mockImplementation(totals.answer)
  vi.mocked(adminApi.reports.sales.byDay).mockImplementation(days.answer)
  vi.mocked(adminApi.reports.sales.topProducts).mockImplementation(products.answer)
  vi.mocked(adminApi.reports.sales.byPaymentMethod).mockImplementation(methods.answer)
  const { rerender } = render(<SalesReportTab dateRange={NOVEMBER} />)
  rerender(<SalesReportTab dateRange={DECEMBER} />)
  return { rerender, totals: totals.requests, days: days.requests, products: products.requests, methods: methods.requests }
}

/** Las respuestas pueden llegar en otro orden: el reporte muestra siempre el último período elegido. */
describe('SalesReportTab', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('conserva las cifras del último período aunque el anterior responda después', async () => {
    const { totals, days, products, methods } = changePeriod()

    await act(async () => {
      totals[1].resolve(summary(1212))
      days[1].resolve([day('2026-12-24')])
      products[1].resolve([product(2, 'Crema de diciembre')])
      methods[1].resolve([method('WEBPAY')])
    })
    await act(async () => {
      totals[0].resolve(summary(1111))
      days[0].resolve([day('2026-11-05')])
      products[0].resolve([product(1, 'Taza de noviembre')])
      methods[0].resolve([method('MANUAL')])
    })

    for (const shown of ['1212', '2026-12-24', 'Crema de diciembre', 'WEBPAY']) {
      expect(screen.getByText(shown)).toBeInTheDocument()
    }
    for (const stale of ['1111', '2026-11-05', 'Taza de noviembre', 'MANUAL']) {
      expect(screen.queryByText(stale)).not.toBeInTheDocument()
    }
  })

  it('ignora los errores del período anterior, pero avisa los del último', async () => {
    const { totals, days, products, methods } = changePeriod()

    await act(async () => totals[1].resolve(summary(1212)))
    await act(async () => [totals, days, products, methods].forEach((requests) => requests[0].reject({ message: 'timeout' })))
    expect(toast.error).not.toHaveBeenCalled()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByText('1212')).toBeInTheDocument()

    await act(async () => [days, products, methods].forEach((requests) => requests[1].reject({ message: 'timeout' })))
    expect(vi.mocked(toast.error).mock.calls.map(([message]) => message)).toEqual([
      'No se pudo cargar la serie de ventas',
      'No se pudieron cargar los productos más vendidos',
      'No se pudo cargar el desglose por método de pago',
    ])
  })

  // Quedaban las filas del período anterior bajo las fechas nuevas. «Sin datos» tampoco sirve: parecería que no se vendió.
  it('si una tabla no carga, se vacía y lo dice', async () => {
    const { rerender, days, products, methods } = changePeriod()
    vi.mocked(adminApi.reports.sales.summary).mockResolvedValue(summary(0))
    await act(async () => {
      days[1].resolve([day('2026-12-24')])
      products[1].resolve([product(2, 'Crema de diciembre')])
      methods[1].resolve([method('WEBPAY')])
    })
    expect(screen.getByText('Crema de diciembre')).toBeInTheDocument()
    vi.mocked(adminApi.reports.sales.byDay).mockRejectedValue({ message: 'timeout' })
    vi.mocked(adminApi.reports.sales.topProducts).mockRejectedValue({ message: 'timeout' })
    vi.mocked(adminApi.reports.sales.byPaymentMethod).mockRejectedValue({ message: 'timeout' })

    rerender(<SalesReportTab dateRange={NOVEMBER} />)

    expect(await screen.findAllByText('No se pudo cargar. Cambia las fechas o recarga la página.')).toHaveLength(3)
    for (const stale of ['2026-12-24', 'Crema de diciembre', 'WEBPAY', 'Sin datos.']) {
      expect(screen.queryByText(stale)).not.toBeInTheDocument()
    }
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
  })
})
