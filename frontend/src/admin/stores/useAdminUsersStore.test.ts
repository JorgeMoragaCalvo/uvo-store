import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Page } from '@/types/api'
import type { AdminUserDto } from '@/admin/types/admin'

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    users: {
      list: vi.fn(),
      delete: vi.fn(),
      toggleStatus: vi.fn(),
      resendInvitation: vi.fn(),
    },
  },
}))

function user(overrides: Partial<AdminUserDto> = {}): AdminUserDto {
  return {
    id: 1,
    name: 'Admin Demo',
    email: 'admin@demo.local',
    phone: null,
    avatar: null,
    active: true,
    lastLoginAt: null,
    notes: null,
    roles: [],
    createdAt: '2026-01-01T00:00:00Z',
    invitationPending: false,
    invitationExpiresAt: null,
    ...overrides,
  }
}

function page(content: AdminUserDto[]): Page<AdminUserDto> {
  return { content, totalElements: content.length, totalPages: 1, number: 0, size: 15 }
}

describe('useAdminUsersStore', () => {
  beforeEach(async () => {
    vi.clearAllMocks()
    const { useAdminUsersStore } = await import('./useAdminUsersStore')
    useAdminUsersStore.setState({ data: null, loading: false })
  })

  it('loads a page of users', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    vi.mocked(adminApi.users.list).mockResolvedValue(page([user()]))
    const { useAdminUsersStore } = await import('./useAdminUsersStore')

    await useAdminUsersStore.getState().fetchList({ page: 1 })

    expect(useAdminUsersStore.getState().data?.content).toHaveLength(1)
    expect(useAdminUsersStore.getState().loading).toBe(false)
  })

  it('resets loading and rethrows when the list request fails', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    vi.mocked(adminApi.users.list).mockRejectedValue(new Error('403 self-action not allowed'))
    const { useAdminUsersStore } = await import('./useAdminUsersStore')

    await expect(useAdminUsersStore.getState().fetchList({ page: 1 })).rejects.toThrow('403 self-action not allowed')
    expect(useAdminUsersStore.getState().loading).toBe(false)
  })

  it('removes a user from the current page after deleting it', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    vi.mocked(adminApi.users.list).mockResolvedValue(page([user({ id: 1 }), user({ id: 2, email: 'otro@demo.local' })]))
    vi.mocked(adminApi.users.delete).mockResolvedValue(undefined)
    const { useAdminUsersStore } = await import('./useAdminUsersStore')
    await useAdminUsersStore.getState().fetchList({ page: 1 })

    await useAdminUsersStore.getState().remove(1)

    expect(useAdminUsersStore.getState().data?.content.map((u) => u.id)).toEqual([2])
  })

  it('replaces a user in place after toggling its status', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    vi.mocked(adminApi.users.list).mockResolvedValue(page([user({ id: 1, active: true })]))
    vi.mocked(adminApi.users.toggleStatus).mockResolvedValue(user({ id: 1, active: false }))
    const { useAdminUsersStore } = await import('./useAdminUsersStore')
    await useAdminUsersStore.getState().fetchList({ page: 1 })

    await useAdminUsersStore.getState().toggleStatus(1)

    expect(useAdminUsersStore.getState().data?.content[0].active).toBe(false)
  })

  it('PROD-06: guarda la fila que devuelve el reenvío, con su nueva caducidad', async () => {
    // Importa porque de `invitationExpiresAt` depende la insignia «caducada» y el intervalo antes del
    // siguiente reenvío: si la fila no se reemplaza, la pantalla sigue mostrando la caducidad vieja.
    const adminApi = (await import('@/admin/services/adminApi')).default
    vi.mocked(adminApi.users.list).mockResolvedValue(
      page([user({ id: 1, invitationPending: true, invitationExpiresAt: '2026-01-02T00:00:00Z' })]),
    )
    vi.mocked(adminApi.users.resendInvitation).mockResolvedValue(
      user({ id: 1, invitationPending: true, invitationExpiresAt: '2026-02-01T00:00:00Z' }),
    )
    const { useAdminUsersStore } = await import('./useAdminUsersStore')
    await useAdminUsersStore.getState().fetchList({ page: 1 })

    await useAdminUsersStore.getState().resendInvitation(1)

    expect(adminApi.users.resendInvitation).toHaveBeenCalledWith(1)
    expect(useAdminUsersStore.getState().data?.content[0].invitationExpiresAt).toBe('2026-02-01T00:00:00Z')
  })

  // Cada letra del buscador pide la lista de nuevo, y las respuestas pueden llegar en otro orden.
  it('keeps the last search even if an older response arrives later', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    const { useAdminUsersStore } = await import('./useAdminUsersStore')
    let answerOld!: (data: Page<AdminUserDto>) => void
    vi.mocked(adminApi.users.list)
      .mockReturnValueOnce(new Promise((resolve) => (answerOld = resolve)))
      .mockResolvedValueOnce(page([user({ id: 2 })]))

    const old = useAdminUsersStore.getState().fetchList({ page: 1 })
    await useAdminUsersStore.getState().fetchList({ search: 'ana', page: 1 })
    answerOld(page([user({ id: 1 }), user({ id: 2 })]))
    await old

    expect(useAdminUsersStore.getState().data?.content.map((item) => item.id)).toEqual([2])
  })

  it('ignores the failure of an older request and keeps waiting for the last one', async () => {
    const adminApi = (await import('@/admin/services/adminApi')).default
    const { useAdminUsersStore } = await import('./useAdminUsersStore')
    let answerLast!: (data: Page<AdminUserDto>) => void
    vi.mocked(adminApi.users.list)
      .mockRejectedValueOnce(new Error('timeout'))
      .mockReturnValueOnce(new Promise((resolve) => (answerLast = resolve)))

    const old = useAdminUsersStore.getState().fetchList({ page: 1 })
    const last = useAdminUsersStore.getState().fetchList({ search: 'ana', page: 1 })
    await expect(old).resolves.toBeUndefined()
    expect(useAdminUsersStore.getState().loading).toBe(true)

    answerLast(page([user({ id: 2 })]))
    await last
    expect(useAdminUsersStore.getState().loading).toBe(false)
    expect(useAdminUsersStore.getState().data?.content.map((item) => item.id)).toEqual([2])
  })
})
