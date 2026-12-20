import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Page } from '@/types/api'
import type { AdminCustomerDetailDto, AdminCustomerSummaryDto, AdminOrderSummary } from '@/admin/types/admin'

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    customers: {
      list: vi.fn(),
      getById: vi.fn(),
      getOrders: vi.fn(),
      delete: vi.fn(),
    },
  },
}))

function summary(overrides: Partial<AdminCustomerSummaryDto> = {}): AdminCustomerSummaryDto {
  return {
    id: 1,
    email: 'cliente@test.local',
    firstName: 'Juan',
    lastName: 'Pérez',
    phone: null,
    accountStatus: 'ACTIVE',
    ordersCount: 2,
    createdAt: '2026-01-01T00:00:00Z',
    ...overrides,
  }
}

function detail(overrides: Partial<AdminCustomerDetailDto> = {}): AdminCustomerDetailDto {
  return {
    id: 1,
    email: 'cliente@test.local',
    firstName: 'Juan',
    lastName: 'Pérez',
    phone: null,
    accountStatus: 'ACTIVE',
    addresses: [],
    stats: { totalOrders: 2, totalSpent: 20000, averageOrder: 10000, completedOrders: 1 },
    createdAt: '2026-01-01T00:00:00Z',
    ...overrides,
  }
}

function page<T>(content: T[]): Page<T> {
  return { content, totalElements: content.length, totalPages: 1, number: 0, size: 20 }
}

describe('useAdminCustomersStore', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')
    useAdminCustomersStore.setState({ data: null, loading: false, detail: null, detailLoading: false, orders: null, ordersLoading: false })
  })

  it('loads a page of customers', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    vi.mocked(adminApi.customers.list).mockResolvedValue(page([summary()]))
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')

    await useAdminCustomersStore.getState().fetchList({ page: 1 })

    expect(useAdminCustomersStore.getState().data?.content).toHaveLength(1)
  })

  it('loads a customer detail', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    vi.mocked(adminApi.customers.getById).mockResolvedValue(detail())
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')

    await useAdminCustomersStore.getState().fetchDetail(1)

    expect(useAdminCustomersStore.getState().detail?.email).toBe('cliente@test.local')
  })

  it('loads a customer order history page', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    const order = { id: 1, orderNumber: 'ORD-1' } as AdminOrderSummary
    vi.mocked(adminApi.customers.getOrders).mockResolvedValue(page([order]))
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')

    await useAdminCustomersStore.getState().fetchOrders(1, 1)

    expect(useAdminCustomersStore.getState().orders?.content).toHaveLength(1)
  })

  it('removes a customer from the current page after deleting it', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    vi.mocked(adminApi.customers.list).mockResolvedValue(page([summary({ id: 1 }), summary({ id: 2 })]))
    vi.mocked(adminApi.customers.delete).mockResolvedValue(undefined)
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')
    await useAdminCustomersStore.getState().fetchList({ page: 1 })

    await useAdminCustomersStore.getState().remove(1)

    expect(useAdminCustomersStore.getState().data?.content.map((c) => c.id)).toEqual([2])
  })

  it('re-fetches the detail in place when refreshing', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    vi.mocked(adminApi.customers.getById).mockResolvedValueOnce(detail()).mockResolvedValueOnce(detail({ phone: '+56911111111' }))
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')
    await useAdminCustomersStore.getState().fetchDetail(1)

    await useAdminCustomersStore.getState().refreshDetail()

    expect(useAdminCustomersStore.getState().detail?.phone).toBe('+56911111111')
  })

  it('does nothing when refreshing without a loaded detail', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')

    await useAdminCustomersStore.getState().refreshDetail()

    expect(adminApi.customers.getById).not.toHaveBeenCalled()
  })

  // Cada letra del buscador pide la lista de nuevo, y las respuestas pueden llegar en otro orden.
  it('keeps the last search even if an older response arrives later', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')
    let answerOld!: (data: Page<AdminCustomerSummaryDto>) => void
    vi.mocked(adminApi.customers.list)
      .mockReturnValueOnce(new Promise((resolve) => (answerOld = resolve)))
      .mockResolvedValueOnce(page([summary({ id: 2 })]))

    const old = useAdminCustomersStore.getState().fetchList({ page: 1 })
    await useAdminCustomersStore.getState().fetchList({ search: 'ana', page: 1 })
    answerOld(page([summary({ id: 1 }), summary({ id: 2 })]))
    await old

    expect(useAdminCustomersStore.getState().data?.content.map((item) => item.id)).toEqual([2])
  })

  it('ignores the failure of an older request and keeps waiting for the last one', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')
    let answerLast!: (data: Page<AdminCustomerSummaryDto>) => void
    vi.mocked(adminApi.customers.list)
      .mockRejectedValueOnce(new Error('timeout'))
      .mockReturnValueOnce(new Promise((resolve) => (answerLast = resolve)))

    const old = useAdminCustomersStore.getState().fetchList({ page: 1 })
    const last = useAdminCustomersStore.getState().fetchList({ search: 'ana', page: 1 })
    await expect(old).resolves.toBeUndefined()
    expect(useAdminCustomersStore.getState().loading).toBe(true)

    answerLast(page([summary({ id: 2 })]))
    await last
    expect(useAdminCustomersStore.getState().loading).toBe(false)
    expect(useAdminCustomersStore.getState().data?.content.map((item) => item.id)).toEqual([2])
  })

  // Al pasar rápido de página, o de un cliente a otro, las respuestas pueden llegar en otro orden.
  it('keeps the last page of orders even if an older response arrives later', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')
    const order = (id: number) => ({ id, orderNumber: `ORD-${id}` }) as AdminOrderSummary
    let answerOld!: (data: Page<AdminOrderSummary>) => void
    vi.mocked(adminApi.customers.getOrders)
      .mockReturnValueOnce(new Promise((resolve) => (answerOld = resolve)))
      .mockResolvedValueOnce(page([order(2)]))

    const old = useAdminCustomersStore.getState().fetchOrders(1, 1)
    await useAdminCustomersStore.getState().fetchOrders(1, 2)
    answerOld(page([order(1)]))
    await old

    expect(useAdminCustomersStore.getState().orders?.content.map((o) => o.id)).toEqual([2])
  })

  it('ignores the failure of an older page of orders and keeps waiting for the last one', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    const { useAdminCustomersStore } = await import('./useAdminCustomersStore')
    const order = (id: number) => ({ id, orderNumber: `ORD-${id}` }) as AdminOrderSummary
    let answerLast!: (data: Page<AdminOrderSummary>) => void
    vi.mocked(adminApi.customers.getOrders)
      .mockRejectedValueOnce(new Error('timeout'))
      .mockReturnValueOnce(new Promise((resolve) => (answerLast = resolve)))

    const old = useAdminCustomersStore.getState().fetchOrders(1, 1)
    const last = useAdminCustomersStore.getState().fetchOrders(1, 2)
    await expect(old).resolves.toBeUndefined()
    expect(useAdminCustomersStore.getState().ordersLoading).toBe(true)

    answerLast(page([order(2)]))
    await last
    expect(useAdminCustomersStore.getState().ordersLoading).toBe(false)
    expect(useAdminCustomersStore.getState().orders?.content.map((o) => o.id)).toEqual([2])
  })
})
