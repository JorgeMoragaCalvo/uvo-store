import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { toast } from 'sonner'
import FiltersPage from './FiltersPage'
import adminApi from '@/admin/services/adminApi'
import { useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import type { SpecFilterDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: { specFilters: { list: vi.fn(), replace: vi.fn() } },
}))

function spec(name: string, enabled: boolean, overrides: Partial<SpecFilterDto> = {}): SpecFilterDto {
  return { key: name.toLowerCase(), name, productsCount: 4, valuesCount: 2, enabled, ...overrides }
}

const material = spec('Material', true)
const origen = spec('Origen', true)
const peso = spec('Peso', false)
const ingredientes = spec('Ingredientes', false, { valuesCount: 0 })

function renderPage(permissions = ['products.view', 'products.manage']) {
  useAdminAuthStore.setState({ token: 'jwt', user: { id: 1, name: 'Admin', email: 'admin@test.local', permissions } })
  return render(<FiltersPage />)
}

function names() {
  return screen
    .getAllByRole('row')
    .slice(1)
    .map((row) => within(row).getAllByRole('cell')[0].firstChild?.textContent)
}

// Etapa 3 por rubro. Qué características sirven de filtro en la tienda.
describe('FiltersPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.specFilters.list).mockResolvedValue([material, origen, peso, ingredientes])
  })

  it('lists each spec with its products, its values and whether the store filters by it', async () => {
    renderPage()

    const row = (await screen.findByText('Material')).closest('tr') as HTMLElement
    expect(within(row).getAllByRole('cell').slice(1, 3).map((cell) => cell.textContent)).toEqual(['4', '2'])
    expect(screen.getByRole('switch', { name: 'Mostrar Material como filtro' })).toBeChecked()
    expect(screen.getByRole('switch', { name: 'Mostrar Peso como filtro' })).not.toBeChecked()
    expect(screen.getByText(/La marca y los atributos de las variantes/)).toBeInTheDocument()
  })

  it('turns one on at the end of the list, says so, and keeps the focus on its switch', async () => {
    vi.mocked(adminApi.specFilters.replace).mockResolvedValue([material, origen, { ...peso, enabled: true }, ingredientes])
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('switch', { name: 'Mostrar Peso como filtro' }))

    expect(adminApi.specFilters.replace).toHaveBeenCalledWith({ filters: ['material', 'origen', 'peso'] })
    expect(toast.success).toHaveBeenCalledWith('«Peso» ahora es un filtro de la tienda')
    const toggle = screen.getByRole('switch', { name: 'Mostrar Peso como filtro' })
    expect(toggle).toBeChecked()
    expect(toggle).toHaveFocus()
  })

  it('turns one off without touching the others', async () => {
    vi.mocked(adminApi.specFilters.replace).mockResolvedValue([origen, { ...material, enabled: false }, peso, ingredientes])
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('switch', { name: 'Mostrar Material como filtro' }))

    expect(adminApi.specFilters.replace).toHaveBeenCalledWith({ filters: ['origen'] })
    await waitFor(() => expect(names()).toEqual(['Origen', 'Material', 'Peso', 'Ingredientes']))
    expect(toast.success).toHaveBeenCalledWith('«Material» ya no es un filtro de la tienda')
  })

  it('moves one with the arrows, and at the end the focus goes to the arrow that still works', async () => {
    vi.mocked(adminApi.specFilters.replace).mockResolvedValue([origen, material, peso, ingredientes])
    const user = userEvent.setup()
    renderPage()

    expect(await screen.findByRole('button', { name: 'Subir Material' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Bajar Origen' })).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Subir Peso' })).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Bajar Material' }))

    expect(adminApi.specFilters.replace).toHaveBeenCalledWith({ filters: ['origen', 'material'] })
    await waitFor(() => expect(names().slice(0, 2)).toEqual(['Origen', 'Material']))
    expect(screen.getByRole('button', { name: 'Subir Material' })).toHaveFocus()
  })

  it('does not offer a spec whose values are long texts, and lets an unused one be turned off', async () => {
    vi.mocked(adminApi.specFilters.list).mockResolvedValue([{ ...material, productsCount: 0, valuesCount: 0 }, ingredientes])
    renderPage()

    const longTexts = await screen.findByRole('switch', { name: 'Mostrar Ingredientes como filtro' })
    expect(longTexts).toBeDisabled()
    expect(longTexts).toHaveAccessibleDescription('Sus valores son textos largos: no sirve como filtro.')
    const unused = screen.getByRole('switch', { name: 'Mostrar Material como filtro' })
    expect(unused).toBeEnabled()
    expect(unused).toHaveAccessibleDescription(
      'Ningún producto la usa todavía: aparecerá en la tienda cuando la agregues a alguno.',
    )
  })

  it('shows the server message when it rejects the change, and leaves the list as it was', async () => {
    vi.mocked(adminApi.specFilters.replace).mockRejectedValue({
      message: 'La tienda puede mostrar hasta 10 características como filtro.',
    })
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('switch', { name: 'Mostrar Peso como filtro' }))

    await waitFor(() =>
      expect(toast.error).toHaveBeenCalledWith('La tienda puede mostrar hasta 10 características como filtro.'),
    )
    expect(screen.getByRole('switch', { name: 'Mostrar Peso como filtro' })).not.toBeChecked()
  })

  it('is read-only without products.manage', async () => {
    renderPage(['products.view'])

    expect(await screen.findByRole('switch', { name: 'Mostrar Peso como filtro' })).toBeDisabled()
    expect(screen.queryByRole('button', { name: /Subir|Bajar/ })).not.toBeInTheDocument()
  })

  it('says where specs come from when there are none', async () => {
    vi.mocked(adminApi.specFilters.list).mockResolvedValue([])
    renderPage()

    expect(await screen.findByText(/Todavía no hay características/)).toBeInTheDocument()
  })
})
