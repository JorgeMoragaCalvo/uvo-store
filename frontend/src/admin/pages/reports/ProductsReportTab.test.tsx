import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { toast } from 'sonner'
import ProductsReportTab from './ProductsReportTab'
import adminApi from '@/admin/services/adminApi'
import type { CategoryRevenueDto, ProductReportRowDto, ProductsSummaryDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: { reports: { products: { summary: vi.fn(), list: vi.fn(), byCategory: vi.fn() }, exportCsv: vi.fn() } },
}))

const NOVEMBER = { startDate: '2026-11-01', endDate: '2026-11-30' }
const DECEMBER = { startDate: '2026-12-01', endDate: '2026-12-31' }

function row(id: number, name: string): ProductReportRowDto {
  return {
    id,
    name,
    sku: `SKU-${id}`,
    currentPrice: 1000,
    stock: 5,
    categoryName: null,
    totalQuantity: 1,
    totalRevenue: 1000,
    totalOrders: 1,
    averagePrice: 1000,
  }
}

const page = (content: ProductReportRowDto[]) => ({ content, totalElements: content.length, totalPages: 1, number: 0, size: 15 })
const summary = (uniqueProducts: number): ProductsSummaryDto => ({ totalRevenue: 0, totalQuantity: 0, uniqueProducts, averagePrice: 0 })
const category = (id: number, name: string): CategoryRevenueDto => ({ id, name, productsCount: 1, totalQuantity: 1, totalRevenue: 1000 })

interface Pending<T> {
  resolve: (data: T) => void
  reject: (error: unknown) => void
}

/** Las consultas quedan pendientes: cada prueba decide cuál se responde primero. */
function hold<T>() {
  const requests: Pending<T>[] = []
  return { requests, answer: () => new Promise<T>((resolve, reject) => requests.push({ resolve, reject })) }
}

/** Las respuestas pueden llegar en otro orden: el reporte muestra siempre lo último que se pidió. */
describe('ProductsReportTab', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.reports.products.summary).mockResolvedValue(summary(0))
    vi.mocked(adminApi.reports.products.list).mockResolvedValue(page([]))
    vi.mocked(adminApi.reports.products.byCategory).mockResolvedValue([])
  })

  it('conserva el resultado de la última búsqueda aunque la anterior responda después', async () => {
    const rows = hold<ReturnType<typeof page>>()
    const totals = hold<ProductsSummaryDto>()
    vi.mocked(adminApi.reports.products.list).mockImplementation(rows.answer)
    vi.mocked(adminApi.reports.products.summary).mockImplementation(totals.answer)
    const user = userEvent.setup()
    render(<ProductsReportTab dateRange={DECEMBER} />)
    await user.type(screen.getByRole('textbox', { name: 'Buscar producto' }), 'c')

    await act(async () => {
      rows.requests[1].resolve(page([row(7, 'Crema facial')]))
      totals.requests[1].resolve(summary(71))
    })
    await act(async () => {
      rows.requests[0].resolve(page([row(8, 'Taza sin marca'), row(7, 'Crema facial')]))
      totals.requests[0].resolve(summary(82))
    })

    expect(screen.getByText('Crema facial')).toBeInTheDocument()
    expect(screen.queryByText('Taza sin marca')).not.toBeInTheDocument()
    expect(screen.getByText('71')).toBeInTheDocument()
    expect(screen.queryByText('82')).not.toBeInTheDocument()
  })

  it('conserva las categorías del último período elegido', async () => {
    const categories = hold<CategoryRevenueDto[]>()
    vi.mocked(adminApi.reports.products.byCategory).mockImplementation(categories.answer)
    const { rerender } = render(<ProductsReportTab dateRange={NOVEMBER} />)
    rerender(<ProductsReportTab dateRange={DECEMBER} />)

    await act(async () => categories.requests[1].resolve([category(2, 'Diciembre')]))
    await act(async () => categories.requests[0].resolve([category(1, 'Noviembre')]))

    expect(screen.getByText('Diciembre')).toBeInTheDocument()
    expect(screen.queryByText('Noviembre')).not.toBeInTheDocument()
  })

  it('ignora el error de una búsqueda anterior, pero avisa el de la última', async () => {
    const rows = hold<ReturnType<typeof page>>()
    const totals = hold<ProductsSummaryDto>()
    vi.mocked(adminApi.reports.products.list).mockImplementation(rows.answer)
    vi.mocked(adminApi.reports.products.summary).mockImplementation(totals.answer)
    const user = userEvent.setup()
    render(<ProductsReportTab dateRange={DECEMBER} />)
    await user.type(screen.getByRole('textbox', { name: 'Buscar producto' }), 'c')

    await act(async () => totals.requests[1].resolve(summary(71)))
    await act(async () => {
      rows.requests[0].reject({ message: 'timeout' })
      totals.requests[0].reject({ message: 'timeout' })
    })
    expect(toast.error).not.toHaveBeenCalled()
    expect(screen.getByText('71')).toBeInTheDocument()

    await act(async () => rows.requests[1].reject({ message: 'timeout' }))
    expect(toast.error).toHaveBeenCalledWith('No se pudo cargar el reporte de productos')
  })

  // Quedaban las filas del período anterior bajo las fechas nuevas. «Sin datos» tampoco sirve: parecería que no se vendió.
  it('si una tabla no carga, se vacía y lo dice; al volver a cargar, muestra los datos', async () => {
    vi.mocked(adminApi.reports.products.list).mockResolvedValue(page([row(7, 'Crema facial')]))
    vi.mocked(adminApi.reports.products.byCategory).mockResolvedValue([category(1, 'Noviembre')])
    const { rerender } = render(<ProductsReportTab dateRange={NOVEMBER} />)
    expect(await screen.findByText('Crema facial')).toBeInTheDocument()
    vi.mocked(adminApi.reports.products.list).mockRejectedValue({ message: 'timeout' })
    vi.mocked(adminApi.reports.products.byCategory).mockRejectedValue({ message: 'timeout' })

    rerender(<ProductsReportTab dateRange={DECEMBER} />)

    expect(await screen.findAllByText('No se pudo cargar. Cambia las fechas o recarga la página.')).toHaveLength(2)
    for (const stale of ['Crema facial', 'Noviembre', 'Sin datos.', /resultados/]) {
      expect(screen.queryByText(stale)).not.toBeInTheDocument()
    }

    vi.mocked(adminApi.reports.products.list).mockResolvedValue(page([row(7, 'Crema facial')]))
    vi.mocked(adminApi.reports.products.byCategory).mockResolvedValue([category(1, 'Noviembre')])
    rerender(<ProductsReportTab dateRange={NOVEMBER} />)
    expect(await screen.findByText('Crema facial')).toBeInTheDocument()
    expect(screen.getByText('Noviembre')).toBeInTheDocument()
    expect(screen.queryByText('No se pudo cargar. Cambia las fechas o recarga la página.')).not.toBeInTheDocument()
  })

  // Seguía en la página 3 del período anterior: si el nuevo tenía menos, decía «Sin datos» aunque hubiera ventas.
  it('al cambiar el período vuelve a la página 1, sin pedir antes la página anterior', async () => {
    vi.mocked(adminApi.reports.products.list).mockResolvedValue({ ...page([row(7, 'Crema facial')]), totalElements: 41, totalPages: 3 })
    const user = userEvent.setup()
    const { rerender } = render(<ProductsReportTab dateRange={NOVEMBER} />)
    await user.click(await screen.findByRole('button', { name: 'Siguiente' }))
    expect(adminApi.reports.products.list).toHaveBeenLastCalledWith({ ...NOVEMBER, search: undefined, page: 2 })
    vi.mocked(adminApi.reports.products.list).mockClear()

    rerender(<ProductsReportTab dateRange={DECEMBER} />)

    expect(await screen.findByText('Página 1 de 3 · 41 resultados')).toBeInTheDocument()
    expect(vi.mocked(adminApi.reports.products.list).mock.calls).toEqual([[{ ...DECEMBER, search: undefined, page: 1 }]])
  })

  // Las tarjetas quedaban cargando para siempre, sin aviso. Los otros dos reportes ya lo decían (PROD-24b).
  it('si el resumen no carga, lo dice, y el aviso se va cuando vuelve a cargar', async () => {
    vi.mocked(adminApi.reports.products.summary).mockRejectedValueOnce({ message: 'timeout' }).mockResolvedValue(summary(71))
    const { rerender } = render(<ProductsReportTab dateRange={NOVEMBER} />)

    expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo cargar el resumen del período.')
    expect(screen.getAllByText('Sin datos')).toHaveLength(4)

    rerender(<ProductsReportTab dateRange={DECEMBER} />)
    expect(await screen.findByText('71')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
