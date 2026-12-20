import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { toast } from 'sonner'
import CategoriesList from './CategoriesList'
import adminApi from '@/admin/services/adminApi'
import { useAdminCategoriesStore } from '@/admin/stores/useAdminCategoriesStore'
import type { CategoryDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    categories: { list: vi.fn(), delete: vi.fn(), restore: vi.fn() },
  },
}))

function category(overrides: Partial<CategoryDto> = {}): CategoryDto {
  return {
    id: 4,
    name: 'Temporada',
    slug: 'temporada',
    description: null,
    image: null,
    parentId: null,
    active: true,
    sortOrder: 0,
    parent: null,
    children: [],
    sizeGuideImage: null,
    sizeGuideText: null,
    productsCount: 0,
    ...overrides,
  }
}

function renderList() {
  return render(
    <MemoryRouter>
      <CategoriesList />
    </MemoryRouter>,
  )
}

async function confirmDelete(actor: ReturnType<typeof userEvent.setup>, name: string) {
  await actor.click(await screen.findByRole('button', { name: `Eliminar ${name}` }))
  const dialog = await screen.findByRole('alertdialog')
  await actor.click(within(dialog).getByRole('button', { name: 'Eliminar' }))
}

/**
 * V40. Una categoría vacía se borra; con solo hijos descontinuados se descontinúa; con algo vigente dentro el
 * servidor la rechaza y dice qué queda. El panel muestra cuál de las tres pasó y deja restaurarla.
 */
describe('CategoriesList: eliminar o descontinuar', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    useAdminCategoriesStore.setState({ categories: [], loading: false })
  })

  it('una categoría borrada de verdad dice «Categoría eliminada»', async () => {
    vi.mocked(adminApi.categories.list).mockResolvedValue([category()])
    vi.mocked(adminApi.categories.delete).mockResolvedValue({ outcome: 'DELETED' })
    const actor = userEvent.setup()
    renderList()

    await confirmDelete(actor, 'Temporada')

    await waitFor(() => expect(toast.success).toHaveBeenCalledWith('Categoría eliminada'))
    expect(screen.queryByText('Temporada')).not.toBeInTheDocument()
  })

  it('una categoría descontinuada sale de la lista y dice dónde encontrarla', async () => {
    vi.mocked(adminApi.categories.list).mockResolvedValue([category()])
    vi.mocked(adminApi.categories.delete).mockResolvedValue({ outcome: 'DISCONTINUED' })
    const actor = userEvent.setup()
    renderList()

    await confirmDelete(actor, 'Temporada')

    await waitFor(() =>
      expect(toast.success).toHaveBeenCalledWith('Categoría descontinuada: la encuentras en «Ver descontinuadas»'),
    )
    expect(screen.queryByText('Temporada')).not.toBeInTheDocument()
  })

  it('con productos vigentes dentro muestra el mensaje del servidor y la deja en la lista', async () => {
    const message =
      'La categoría tiene 2 productos vigentes. Muévelos a otra categoría o elimínalos antes de eliminarla.'
    vi.mocked(adminApi.categories.list).mockResolvedValue([category()])
    vi.mocked(adminApi.categories.delete).mockRejectedValue({ message })
    const actor = userEvent.setup()
    renderList()

    await confirmDelete(actor, 'Temporada')

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith(message))
    expect(screen.getByText('Temporada')).toBeInTheDocument()
  })

  it('«Ver descontinuadas» las pide al servidor y solo ofrece «Restaurar»', async () => {
    vi.mocked(adminApi.categories.list).mockImplementation(async (discontinued = false) =>
      discontinued ? [category({ active: false })] : [category({ id: 1, name: 'Vigente' })],
    )
    const actor = userEvent.setup()
    renderList()

    await screen.findByText('Vigente')
    const toggle = screen.getByRole('button', { name: 'Ver descontinuadas' })
    expect(toggle).toHaveAttribute('aria-pressed', 'false')
    await actor.click(toggle)

    await screen.findByText('Temporada')
    expect(adminApi.categories.list).toHaveBeenLastCalledWith(true)
    expect(toggle).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByText('Descontinuada')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Restaurar Temporada' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Editar Temporada' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Eliminar Temporada' })).not.toBeInTheDocument()

    // Y vuelve a las vigentes.
    await actor.click(toggle)
    await screen.findByText('Vigente')
  })

  it('restaurar la saca de la vista; si el servidor la rechaza, muestra su mensaje', async () => {
    vi.mocked(adminApi.categories.list).mockImplementation(async (discontinued = false) =>
      discontinued ? [category({ active: false }), category({ id: 5, name: 'Hija', active: false })] : [],
    )
    vi.mocked(adminApi.categories.restore)
      .mockResolvedValueOnce(category({ active: false }))
      .mockRejectedValueOnce({
        message: 'La categoría «Temporada» está descontinuada: restáurala antes de restaurar esta.',
      })
    const actor = userEvent.setup()
    renderList()

    await actor.click(await screen.findByRole('button', { name: 'Ver descontinuadas' }))
    await actor.click(await screen.findByRole('button', { name: 'Restaurar Temporada' }))

    await waitFor(() =>
      expect(toast.success).toHaveBeenCalledWith('Categoría restaurada: quedó inactiva, actívala cuando esté lista'),
    )
    expect(screen.queryByText('Temporada')).not.toBeInTheDocument()

    await actor.click(screen.getByRole('button', { name: 'Restaurar Hija' }))
    await waitFor(() =>
      expect(toast.error).toHaveBeenCalledWith(
        'La categoría «Temporada» está descontinuada: restáurala antes de restaurar esta.',
      ),
    )
    expect(screen.getByText('Hija')).toBeInTheDocument()
  })

  // Las respuestas pueden llegar en otro orden: las vigentes pisaban a las descontinuadas, con «Restaurar» al lado.
  it('«Ver descontinuadas» enseguida de abrir la lista no termina mostrando las vigentes', async () => {
    const requests: { resolve: (data: CategoryDto[]) => void; reject: (error: unknown) => void }[] = []
    vi.mocked(adminApi.categories.list).mockImplementation(
      () => new Promise((resolve, reject) => requests.push({ resolve, reject })),
    )
    const actor = userEvent.setup()
    renderList()
    await actor.click(screen.getByRole('button', { name: 'Ver descontinuadas' }))

    await act(async () => requests[1].resolve([category({ active: false })]))
    await act(async () => requests[0].resolve([category({ id: 1, name: 'Vigente' })]))

    expect(screen.getByText('Temporada')).toBeInTheDocument()
    expect(screen.queryByText('Vigente')).not.toBeInTheDocument()
  })

  it('el error de la vista anterior no se avisa en la nueva', async () => {
    const requests: { resolve: (data: CategoryDto[]) => void; reject: (error: unknown) => void }[] = []
    vi.mocked(adminApi.categories.list).mockImplementation(
      () => new Promise((resolve, reject) => requests.push({ resolve, reject })),
    )
    const actor = userEvent.setup()
    renderList()
    await actor.click(screen.getByRole('button', { name: 'Ver descontinuadas' }))

    await act(async () => requests[0].reject({ message: 'timeout' }))
    expect(toast.error).not.toHaveBeenCalled()

    await act(async () => requests[1].resolve([category({ active: false })]))
    expect(screen.getByText('Temporada')).toBeInTheDocument()
  })
})
