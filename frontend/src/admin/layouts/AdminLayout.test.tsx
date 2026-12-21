import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'
import AdminLayout from './AdminLayout'
import { useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import { adminApi } from '@/admin/services/adminApi'
import { useAdminBillingStore } from '@/admin/stores/useAdminBillingStore'
import type { StoreBilling } from '@/admin/types/admin'

vi.mock('@/components/ui/sonner', () => ({ Toaster: () => null }))
vi.mock('@/admin/services/adminApi', () => ({
  adminApi: { auth: { logout: vi.fn() }, billing: { get: vi.fn() } },
}))

// A1: the panel used to render all 16 nav entries for anyone holding a token, and typing a URL got
// you the page regardless of role. Cosmetic on its own — the endpoints are enforced with
// @PreAuthorize — but without it a restricted admin sees a menu full of sections that 403.
function renderAt(path: string, permissions: string[]) {
  useAdminAuthStore.setState({
    token: 'jwt',
    user: { id: 1, name: 'Admin', email: 'admin@test.local', permissions },
  })

  const router = createMemoryRouter(
    [
      {
        path: '/admin',
        element: <AdminLayout />,
        children: [
          { index: true, element: <p>Dashboard</p> },
          { path: 'products', element: <p>Listado de productos</p>, handle: { permission: 'products.view' } },
          { path: 'users', element: <p>Listado de usuarios</p>, handle: { permission: 'users.view' } },
          { path: 'orders', element: <p>Listado de pedidos</p>, handle: { permission: 'orders.view' } },
          { path: 'suscripcion', element: <p>Pantalla de suscripción</p> },
        ],
      },
      { path: '/admin/login', element: <p>Pantalla de login</p> },
    ],
    { initialEntries: [path] },
  )
  return render(<RouterProvider router={router} />)
}

describe('AdminLayout permissions', () => {
  beforeEach(() => {
    useAdminAuthStore.setState({ token: null, user: null })
    useAdminBillingStore.setState({ billing: null })
    vi.mocked(adminApi.billing.get).mockResolvedValue(billing('ACTIVA', false))
  })

  it('only shows the sections the role grants', () => {
    renderAt('/admin', ['products.view'])

    expect(screen.getByRole('link', { name: /productos/i })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /^usuarios$/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /roles/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /pasarelas/i })).not.toBeInTheDocument()
  })

  // Etapa 1 por rubro. Los atributos son parte del catálogo: los ve quien ve los productos.
  it('shows «Atributos» to whoever can see the products', () => {
    renderAt('/admin', ['products.view'])

    expect(screen.getByRole('link', { name: /atributos/i })).toHaveAttribute('href', '/admin/attributes')
  })

  it('shows «Marcas» to whoever can see the products', () => {
    renderAt('/admin', ['products.view'])

    expect(screen.getByRole('link', { name: /marcas/i })).toHaveAttribute('href', '/admin/brands')
  })

  it('shows «Filtros» to whoever can see the products', () => {
    renderAt('/admin', ['products.view'])

    expect(screen.getByRole('link', { name: /filtros/i })).toHaveAttribute('href', '/admin/filters')
  })

  it('hides «Atributos», «Marcas» and «Filtros» without products.view', () => {
    renderAt('/admin', ['orders.view'])

    expect(screen.queryByRole('link', { name: /atributos/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /marcas/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /filtros/i })).not.toBeInTheDocument()
  })

  it('always shows the dashboard, whatever the role', () => {
    renderAt('/admin', [])

    expect(screen.getByRole('link', { name: /dashboard/i })).toBeInTheDocument()
  })

  it('renders the section when the permission is held', () => {
    renderAt('/admin/products', ['products.view'])

    expect(screen.getByText('Listado de productos')).toBeInTheDocument()
  })

  it('refuses a section reached by typing its URL without the permission', () => {
    renderAt('/admin/users', ['products.view'])

    expect(screen.queryByText('Listado de usuarios')).not.toBeInTheDocument()
    expect(screen.getByText(/no tienes permiso/i)).toBeInTheDocument()
  })

  it('shows a full-access admin everything', () => {
    renderAt('/admin', ['products.view', 'users.view', 'roles.view', 'payments.view'])

    expect(screen.getByRole('link', { name: /productos/i })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /^usuarios$/i })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /roles/i })).toBeInTheDocument()
  })
})

// PROD-24b.
describe('AdminLayout accessibility', () => {
  it('titles the tab after the current section', () => {
    renderAt('/admin/products', ['products.view'])

    expect(document.title).toBe('Productos · Panel de administración')
  })

  it('offers a skip link to the content and names the mobile menu button', () => {
    renderAt('/admin', [])

    expect(screen.getByRole('link', { name: 'Saltar al contenido' })).toHaveAttribute('href', '#admin-main')
    expect(screen.getByRole('button', { name: 'Abrir menú' })).toBeInTheDocument()
  })

  it('closes the mobile menu when a section is picked', async () => {
    const user = userEvent.setup()
    renderAt('/admin', ['products.view'])

    await user.click(screen.getByRole('button', { name: 'Abrir menú' }))
    const menu = await screen.findByRole('dialog', { name: 'UvoStore Admin' })
    await user.click(within(menu).getByRole('link', { name: /productos/i }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(screen.getByText('Listado de productos')).toBeInTheDocument()
  })
})

// GAP-13. «Salir» revoca el token en el servidor antes de borrarlo del navegador.
describe('AdminLayout logout', () => {
  it('waits for the server to revoke the token before clearing the session', async () => {
    let revoke: () => void = () => {}
    vi.mocked(adminApi.auth.logout).mockReturnValue(new Promise<void>((resolve) => { revoke = resolve }))
    const user = userEvent.setup()
    renderAt('/admin', [])

    await user.click(screen.getByRole('button', { name: 'Salir' }))

    // Mientras el servidor no contesta, la sesión sigue: un login nuevo antes de la revocación sería revocado.
    expect(adminApi.auth.logout).toHaveBeenCalledTimes(1)
    expect(useAdminAuthStore.getState().token).toBe('jwt')
    expect(screen.queryByText('Pantalla de login')).not.toBeInTheDocument()

    revoke()

    expect(await screen.findByText('Pantalla de login')).toBeInTheDocument()
    expect(useAdminAuthStore.getState().token).toBeNull()
  })

  it('still logs out locally when the server call fails', async () => {
    vi.mocked(adminApi.auth.logout).mockRejectedValue({ message: 'Sin conexión' })
    const user = userEvent.setup()
    renderAt('/admin', [])

    await user.click(screen.getByRole('button', { name: 'Salir' }))

    expect(await screen.findByText('Pantalla de login')).toBeInTheDocument()
    expect(useAdminAuthStore.getState().token).toBeNull()
    expect(useAdminAuthStore.getState().user).toBeNull()
  })
})

function billing(state: StoreBilling['state'], managed = true, extra: Partial<StoreBilling> = {}): StoreBilling {
  return {
    state, managed, stale: false, since: '2026-12-01T03:00:00Z', restrictAt: '2026-12-10T03:00:00Z',
    suspendAt: '2026-12-17T03:00:00Z', retentionUntil: null, graceUntil: null, checkedAt: '2026-12-15T12:00:00Z',
    ...extra,
  }
}

// F3. La suscripción de la tienda en UvoPOS: franja, menú y bloqueo cuando está suspendida.
describe('AdminLayout subscription', () => {
  beforeEach(() => {
    vi.mocked(adminApi.billing.get).mockClear()
    useAdminAuthStore.setState({ token: null, user: null })
    useAdminBillingStore.setState({ billing: null })
  })

  it('shows no notice and no menu entry when the store is not managed by UvoPOS', async () => {
    vi.mocked(adminApi.billing.get).mockResolvedValue(billing('ACTIVA', false))
    renderAt('/admin', ['products.view'])

    await waitFor(() => expect(adminApi.billing.get).toHaveBeenCalled())
    expect(screen.queryByRole('link', { name: /suscripción/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('status')).not.toBeInTheDocument()
  })

  it('warns while the payment is overdue, with the dates that follow', async () => {
    vi.mocked(adminApi.billing.get).mockResolvedValue(billing('AVISO'))
    renderAt('/admin/products', ['products.view'])

    const notice = await screen.findByRole('status')
    expect(notice).toHaveTextContent(/pago vencido/i)
    expect(notice).toHaveTextContent(/solo lectura/i)
    expect(screen.getByText('Listado de productos')).toBeInTheDocument()
    expect(screen.getAllByRole('link', { name: /suscripción/i }).length).toBeGreaterThan(0)
  })

  it('blocks the sections a suspended store cannot use, but keeps orders', async () => {
    vi.mocked(adminApi.billing.get).mockResolvedValue(billing('SUSPENDIDA'))
    renderAt('/admin/products', ['products.view', 'orders.view'])

    expect(await screen.findByText(/no está disponible mientras la tienda esté suspendida/i)).toBeInTheDocument()
    expect(screen.queryByText('Listado de productos')).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /productos/i })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: /órdenes/i })).toBeInTheDocument()
  })

  it('lets a suspended store read its orders', async () => {
    vi.mocked(adminApi.billing.get).mockResolvedValue(billing('SUSPENDIDA'))
    renderAt('/admin/orders', ['orders.view'])

    await screen.findByRole('status')
    expect(screen.getByText('Listado de pedidos')).toBeInTheDocument()
  })

  it('re-reads the state when a request is refused for the subscription', async () => {
    vi.mocked(adminApi.billing.get).mockResolvedValue(billing('ACTIVA'))
    renderAt('/admin/products', ['products.view'])
    await waitFor(() => expect(adminApi.billing.get).toHaveBeenCalledTimes(1))

    vi.mocked(adminApi.billing.get).mockResolvedValue(billing('RESTRINGIDA'))
    window.dispatchEvent(new Event('uvostore:billing-blocked'))

    expect(await screen.findByRole('status')).toHaveTextContent(/solo lectura/i)
  })
})
