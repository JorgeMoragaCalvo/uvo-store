import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { toast } from 'sonner'
import BrandsPage from './BrandsPage'
import adminApi from '@/admin/services/adminApi'
import { useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import type { BrandDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: { brands: { list: vi.fn(), create: vi.fn(), update: vi.fn(), delete: vi.fn() } },
}))

const adidas: BrandDto = { id: 1, name: 'Adidas', slug: 'adidas', productsCount: 3 }
const puma: BrandDto = { id: 2, name: 'Puma', slug: 'puma', productsCount: 0 }

function renderPage(permissions = ['products.view', 'products.manage']) {
  useAdminAuthStore.setState({ token: 'jwt', user: { id: 1, name: 'Admin', email: 'admin@test.local', permissions } })
  return render(<BrandsPage />)
}

function rows() {
  return screen
    .getAllByRole('row')
    .slice(1)
    .map((row) => within(row).getAllByRole('cell').slice(0, 2).map((cell) => cell.textContent))
}

// Etapa 2 por rubro. Las marcas de la tienda.
describe('BrandsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.brands.list).mockResolvedValue([adidas, puma])
  })

  it('lists each brand with how many products it has', async () => {
    renderPage()

    await screen.findByText('Adidas')
    expect(rows()).toEqual([
      ['Adidas', '3'],
      ['Puma', '0'],
    ])
  })

  it('creates a brand and shows it in its place', async () => {
    vi.mocked(adminApi.brands.create).mockResolvedValue({ id: 3, name: 'Nike', slug: 'nike', productsCount: 0 })
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Nueva marca' }))
    const dialog = screen.getByRole('dialog', { name: 'Nueva marca' })
    await user.type(within(dialog).getByLabelText('Nombre'), '  Nike ')
    await user.click(within(dialog).getByRole('button', { name: 'Guardar' }))

    expect(adminApi.brands.create).toHaveBeenCalledWith({ name: 'Nike' })
    await screen.findByText('Nike')
    expect(rows().map(([name]) => name)).toEqual(['Adidas', 'Nike', 'Puma'])
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  // La única fila visible se leería como la única marca de la tienda.
  it('does not show a brand created over a failed list as the only one', async () => {
    vi.mocked(adminApi.brands.list).mockReset().mockRejectedValueOnce({ message: 'timeout' }).mockResolvedValue([adidas, puma])
    vi.mocked(adminApi.brands.create).mockResolvedValue({ id: 3, name: 'Nike', slug: 'nike', productsCount: 0 })
    const user = userEvent.setup()
    renderPage()

    await screen.findByText('No se pudieron cargar las marcas.')
    await user.click(screen.getByRole('button', { name: 'Nueva marca' }))
    const dialog = screen.getByRole('dialog', { name: 'Nueva marca' })
    await user.type(within(dialog).getByLabelText('Nombre'), 'Nike')
    await user.click(within(dialog).getByRole('button', { name: 'Guardar' }))

    await waitFor(() => expect(toast.success).toHaveBeenCalled())
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
    expect(screen.getByText('No se pudieron cargar las marcas.')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByText('Adidas')).toBeInTheDocument()
  })

  it('renames a brand from its current name', async () => {
    vi.mocked(adminApi.brands.update).mockResolvedValue({ ...puma, name: 'Puma Chile', slug: 'puma-chile' })
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Editar Puma' }))
    const input = within(screen.getByRole('dialog', { name: 'Editar marca' })).getByLabelText('Nombre')
    expect(input).toHaveValue('Puma')
    await user.type(input, ' Chile{Enter}')

    expect(adminApi.brands.update).toHaveBeenCalledWith(2, { name: 'Puma Chile' })
    expect(await screen.findByText('Puma Chile')).toBeInTheDocument()
  })

  it('keeps the dialog open with the server message when the name is taken', async () => {
    vi.mocked(adminApi.brands.create).mockRejectedValue({ message: 'Ya existe la marca «Puma».' })
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Nueva marca' }))
    await user.type(screen.getByLabelText('Nombre'), 'PUMA{Enter}')

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Ya existe la marca «Puma».'))
    expect(screen.getByRole('dialog', { name: 'Nueva marca' })).toBeInTheDocument()
  })

  it('deletes an unused brand, and explains why one in use stays', async () => {
    vi.mocked(adminApi.brands.delete).mockResolvedValueOnce(undefined)
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Eliminar Puma' }))
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Eliminar' }))
    await waitFor(() => expect(screen.queryByText('Puma')).not.toBeInTheDocument())
    expect(adminApi.brands.delete).toHaveBeenCalledWith(2)

    const message = 'La marca «Adidas» la usan 3 productos: no se puede eliminar. Quítala antes de esos productos.'
    vi.mocked(adminApi.brands.delete).mockRejectedValueOnce({ message })
    await user.click(screen.getByRole('button', { name: 'Eliminar Adidas' }))
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Eliminar' }))

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith(message))
    expect(screen.getByText('Adidas')).toBeInTheDocument()
  })

  it('only lists them without products.manage', async () => {
    renderPage(['products.view'])

    await screen.findByText('Adidas')
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  it('says so when there are none', async () => {
    vi.mocked(adminApi.brands.list).mockResolvedValue([])
    renderPage()

    expect(await screen.findByText(/todavía no hay marcas/i)).toBeInTheDocument()
  })
})
