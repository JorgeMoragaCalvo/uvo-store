import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { toast } from 'sonner'
import ProductsList from './ProductsList'
import adminApi from '@/admin/services/adminApi'
import { useAdminProductsStore } from '@/admin/stores/useAdminProductsStore'
import type { ProductDto } from '@/admin/types/admin'
import type { Page } from '@/types/api'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn(), info: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    products: {
      list: vi.fn(),
      delete: vi.fn(),
      restore: vi.fn(),
      toggleActive: vi.fn(),
      posSyncStatus: vi.fn(() => Promise.resolve([])),
    },
  },
}))

function product(overrides: Partial<ProductDto> = {}): ProductDto {
  return {
    id: 7,
    name: 'Crema facial',
    slug: 'crema-facial',
    shortDescription: null,
    description: null,
    productType: 'simple',
    sku: 'CF-1',
    price: 9990,
    compareAtPrice: null,
    formattedPrice: '$9.990',
    stock: 3,
    inStock: true,
    manageStock: true,
    featuredImage: null,
    images: [],
    active: true,
    featured: false,
    metaTitle: null,
    metaDescription: null,
    category: null,
    variations: [],
    variationsCount: null,
    variantOptions: [],
    brand: null,
    specs: [],
    sizeGuide: null,
    weight: null,
    pickupOnly: false,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
    ...overrides,
  }
}

function page(content: ProductDto[]): Page<ProductDto> {
  return { content, totalElements: content.length, totalPages: 1, number: 0, size: 15 }
}

function renderList() {
  return render(
    <MemoryRouter>
      <ProductsList />
    </MemoryRouter>,
  )
}

async function confirmDelete(actor: ReturnType<typeof userEvent.setup>, name: string) {
  await actor.click(await screen.findByRole('button', { name: `Eliminar ${name}` }))
  const dialog = await screen.findByRole('alertdialog')
  await actor.click(within(dialog).getByRole('button', { name: 'Eliminar' }))
}

/**
 * V40. «Eliminar» borra lo que nadie usa y descontinúa lo que tiene ventas o vínculo con el POS. El panel tiene que
 * decir cuál de las dos pasó —si no, el producto «desaparece» igual en los dos casos— y dejar restaurarlo.
 */
describe('ProductsList: eliminar o descontinuar', () => {
  beforeAll(() => {
    // El Select de Radix usa estas APIs del puntero y del scroll, que jsdom no implementa.
    Element.prototype.hasPointerCapture ??= () => false
    Element.prototype.releasePointerCapture ??= () => {}
    Element.prototype.scrollIntoView ??= () => {}
  })

  beforeEach(() => {
    vi.clearAllMocks()
    useAdminProductsStore.setState({ data: null, loading: false })
  })

  it('F4: marca los productos de UvoPOS y los que tienen un cambio pendiente o rechazado', async () => {
    vi.mocked(adminApi.products.list).mockResolvedValue(
      page([product(), product({ id: 8, name: 'Jabón' }), product({ id: 9, name: 'Toalla' })]),
    )
    vi.mocked(adminApi.products.posSyncStatus).mockResolvedValue([
      { productId: 7, linked: true, commandKind: null, commandStatus: null },
      { productId: 8, linked: true, commandKind: 'PRODUCT_EDIT', commandStatus: 'PENDING' },
      { productId: 9, linked: true, commandKind: 'STOCK_ADJUST', commandStatus: 'REJECTED' },
    ])
    renderList()

    expect(await screen.findByText('Pendiente en UvoPOS')).toBeInTheDocument()
    expect(screen.getByText('UvoPOS')).toBeInTheDocument()
    expect(screen.getByText('Rechazado por UvoPOS')).toBeInTheDocument()
    expect(adminApi.products.posSyncStatus).toHaveBeenCalledWith([7, 8, 9])
  })

  it('muestra la marca bajo el nombre, y dice que se puede buscar por ella', async () => {
    vi.mocked(adminApi.products.posSyncStatus).mockResolvedValue([])
    vi.mocked(adminApi.products.list).mockResolvedValue(
      page([product({ brand: { id: 5, name: 'Nivea', slug: 'nivea' } }), product({ id: 99, name: 'Sin marca' })]),
    )
    renderList()

    expect((await screen.findByText('Crema facial')).closest('td')).toHaveTextContent('Crema facialNivea')
    expect(screen.getByText('Sin marca').closest('td')).toHaveTextContent(/^Sin marca$/)
    expect(screen.getByPlaceholderText('Buscar por nombre, SKU o marca…')).toBeInTheDocument()
  })

  it('el diálogo avisa que con ventas o POS se descontinúa en vez de borrarse', async () => {
    vi.mocked(adminApi.products.list).mockResolvedValue(page([product()]))
    const actor = userEvent.setup()
    renderList()

    await actor.click(await screen.findByRole('button', { name: 'Eliminar Crema facial' }))

    expect(await screen.findByRole('alertdialog')).toHaveTextContent(
      /tiene ventas o está vinculado al POS, se descontinuará en lugar de eliminarse/,
    )
  })

  it('un producto borrado de verdad dice «Producto eliminado»', async () => {
    vi.mocked(adminApi.products.list).mockResolvedValue(page([product()]))
    vi.mocked(adminApi.products.delete).mockResolvedValue({ outcome: 'DELETED' })
    const actor = userEvent.setup()
    renderList()

    await confirmDelete(actor, 'Crema facial')

    await waitFor(() => expect(toast.success).toHaveBeenCalledWith('Producto eliminado'))
    expect(screen.queryByText('Crema facial')).not.toBeInTheDocument()
  })

  it('un producto descontinuado sale de la lista y dice dónde encontrarlo', async () => {
    vi.mocked(adminApi.products.list).mockResolvedValue(page([product()]))
    vi.mocked(adminApi.products.delete).mockResolvedValue({ outcome: 'DISCONTINUED' })
    const actor = userEvent.setup()
    renderList()

    await confirmDelete(actor, 'Crema facial')

    await waitFor(() =>
      expect(toast.success).toHaveBeenCalledWith('Producto descontinuado: lo encuentras en el filtro «Descontinuados»'),
    )
    expect(screen.queryByText('Crema facial')).not.toBeInTheDocument()
    await waitFor(() => expect(screen.getByRole('heading', { level: 1, name: 'Productos' })).toHaveFocus())
  })

  it('un borrado rechazado muestra el mensaje del servidor', async () => {
    vi.mocked(adminApi.products.list).mockResolvedValue(page([product()]))
    vi.mocked(adminApi.products.delete).mockRejectedValue({ message: 'Mensaje del servidor' })
    const actor = userEvent.setup()
    renderList()

    await confirmDelete(actor, 'Crema facial')

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Mensaje del servidor'))
  })

  it('el filtro «Descontinuados» los pide al servidor y solo ofrece «Restaurar»', async () => {
    vi.mocked(adminApi.products.list)
      .mockResolvedValueOnce(page([product({ id: 1, name: 'Vigente' })]))
      .mockResolvedValue(page([product({ name: 'Crema facial', active: false })]))
    const actor = userEvent.setup()
    renderList()

    await screen.findByText('Vigente')
    await actor.click(screen.getByRole('combobox', { name: 'Filtrar por estado' }))
    await actor.click(within(await screen.findByRole('listbox')).getByRole('option', { name: 'Descontinuados' }))

    await screen.findByText('Crema facial')
    expect(adminApi.products.list).toHaveBeenLastCalledWith(
      expect.objectContaining({ discontinued: true, active: undefined, page: 1 }),
    )
    expect(screen.getByText('Descontinuado')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Restaurar Crema facial' })).toBeInTheDocument()
    // Un descontinuado no se edita, no se activa ni se vuelve a eliminar: primero se restaura.
    expect(screen.queryByRole('link', { name: 'Editar Crema facial' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Eliminar Crema facial' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Activo: Crema facial' })).not.toBeInTheDocument()
  })

  it('la lista normal no pide los descontinuados', async () => {
    vi.mocked(adminApi.products.list).mockResolvedValue(page([product()]))
    renderList()

    await screen.findByText('Crema facial')
    expect(adminApi.products.list).toHaveBeenCalledWith(
      expect.objectContaining({ discontinued: undefined, active: undefined }),
    )
  })

  it('restaurar lo saca de la vista y avisa que quedó inactivo', async () => {
    vi.mocked(adminApi.products.list)
      .mockResolvedValueOnce(page([]))
      .mockResolvedValue(page([product({ active: false })]))
    vi.mocked(adminApi.products.restore).mockResolvedValue(product({ active: false }))
    const actor = userEvent.setup()
    renderList()

    await actor.click(await screen.findByRole('combobox', { name: 'Filtrar por estado' }))
    await actor.click(within(await screen.findByRole('listbox')).getByRole('option', { name: 'Descontinuados' }))
    await actor.click(await screen.findByRole('button', { name: 'Restaurar Crema facial' }))

    await waitFor(() => expect(adminApi.products.restore).toHaveBeenCalledWith(7))
    expect(toast.success).toHaveBeenCalledWith('Producto restaurado: quedó inactivo, actívalo cuando esté listo')
    expect(screen.queryByText('Crema facial')).not.toBeInTheDocument()
  })

  it('la columna Stock dice «Sin gestión» en vez de una cifra cuando el producto no gestiona stock', async () => {
    vi.mocked(adminApi.products.list).mockResolvedValue(
      page([
        product({ id: 1, name: 'Gestionado', stock: 4 }),
        product({ id: 2, name: 'A pedido', stock: 0, manageStock: false }),
      ]),
    )
    renderList()

    const managed = (await screen.findByText('Gestionado')).closest('tr')!
    const unmanaged = screen.getByText('A pedido').closest('tr')!
    expect(within(managed).getByRole('cell', { name: '4' })).toBeInTheDocument()
    expect(within(unmanaged).getByRole('cell', { name: 'Sin gestión' })).toBeInTheDocument()
    expect(within(unmanaged).queryByRole('cell', { name: '0' })).not.toBeInTheDocument()
  })

  it('una restauración rechazada muestra el mensaje del servidor', async () => {
    const message = 'La categoría «Temporada» está descontinuada: restáurala antes de restaurar este producto.'
    vi.mocked(adminApi.products.list)
      .mockResolvedValueOnce(page([]))
      .mockResolvedValue(page([product({ active: false })]))
    vi.mocked(adminApi.products.restore).mockRejectedValue({ message })
    const actor = userEvent.setup()
    renderList()

    await actor.click(await screen.findByRole('combobox', { name: 'Filtrar por estado' }))
    await actor.click(within(await screen.findByRole('listbox')).getByRole('option', { name: 'Descontinuados' }))
    await actor.click(await screen.findByRole('button', { name: 'Restaurar Crema facial' }))

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith(message))
    expect(screen.getByText('Crema facial')).toBeInTheDocument()
  })

  it('F6: el estado de un producto de UvoPOS queda pendiente del POS en vez de cambiar', async () => {
    vi.mocked(adminApi.products.list).mockResolvedValue(page([product()]))
    vi.mocked(adminApi.products.posSyncStatus)
      .mockResolvedValueOnce([{ productId: 7, linked: true, commandKind: null, commandStatus: null }])
      .mockResolvedValue([{ productId: 7, linked: true, commandKind: 'PRODUCT_EDIT', commandStatus: 'PENDING' }])
    // El servidor devuelve el producto como estaba: el cambio espera a UvoPOS.
    vi.mocked(adminApi.products.toggleActive).mockResolvedValue(product())
    const actor = userEvent.setup()
    renderList()

    await actor.click(await screen.findByRole('button', { name: 'Activo: Crema facial' }))

    await waitFor(() =>
      expect(toast.info).toHaveBeenCalledWith('Enviado a UvoPOS: la tienda lo cambia cuando el POS lo confirme'),
    )
    expect(await screen.findByText('Pendiente en UvoPOS')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Activo: Crema facial' })).toHaveTextContent('Activo')
  })

  it('el estado de un producto propio de la tienda cambia sin aviso', async () => {
    vi.mocked(adminApi.products.list).mockResolvedValue(page([product()]))
    vi.mocked(adminApi.products.toggleActive).mockResolvedValue(product({ active: false }))
    const actor = userEvent.setup()
    renderList()

    await actor.click(await screen.findByRole('button', { name: 'Activo: Crema facial' }))

    await waitFor(() => expect(screen.getByRole('button', { name: 'Activo: Crema facial' })).toHaveTextContent('Inactivo'))
    expect(toast.info).not.toHaveBeenCalled()
  })
})

/**
 * Cada letra escrita en el buscador pide la lista de nuevo, y las respuestas pueden llegar en otro orden: la de la lista
 * completa pisaba la de la búsqueda, y quedaban a la vista productos que no calzaban con lo escrito.
 */
describe('ProductsList: buscar', () => {
  const taza = product({ id: 8, name: 'Taza sin marca', slug: 'taza-sin-marca' })
  const crema = product()

  /** Las consultas quedan pendientes: cada prueba decide cuál se responde primero. */
  function pending() {
    const requests: { search?: string; resolve: (data: Page<ProductDto>) => void; reject: (error: unknown) => void }[] = []
    vi.mocked(adminApi.products.list).mockImplementation(
      (params) => new Promise((resolve, reject) => requests.push({ search: params.search, resolve, reject })),
    )
    return requests
  }

  beforeEach(() => {
    vi.clearAllMocks()
    useAdminProductsStore.setState({ data: null, loading: false })
  })

  it('keeps the result of what was typed last, even if an older response arrives later', async () => {
    const requests = pending()
    const user = userEvent.setup()
    renderList()
    await user.type(screen.getByRole('textbox', { name: 'Buscar productos' }), 'c')
    expect(requests.map((request) => request.search)).toEqual([undefined, 'c'])

    await act(async () => requests[1].resolve(page([crema])))
    expect(await screen.findByText('Crema facial')).toBeInTheDocument()
    await act(async () => requests[0].resolve(page([taza, crema])))

    expect(screen.getByText('Crema facial')).toBeInTheDocument()
    expect(screen.queryByText('Taza sin marca')).not.toBeInTheDocument()
  })

  it('does not show an older response while the last one is on its way', async () => {
    const requests = pending()
    const user = userEvent.setup()
    renderList()
    await user.type(screen.getByRole('textbox', { name: 'Buscar productos' }), 'c')

    await act(async () => requests[0].resolve(page([taza, crema])))
    expect(screen.queryByText('Taza sin marca')).not.toBeInTheDocument()

    await act(async () => requests[1].resolve(page([crema])))
    expect(await screen.findByText('Crema facial')).toBeInTheDocument()
  })

  it('ignores the failure of an older request, but not of the last one', async () => {
    const requests = pending()
    const user = userEvent.setup()
    renderList()
    await user.type(screen.getByRole('textbox', { name: 'Buscar productos' }), 'cr')

    await act(async () => requests[0].reject({ message: 'timeout' }))
    expect(toast.error).not.toHaveBeenCalled()

    await act(async () => requests[2].reject({ message: 'timeout' }))
    expect(toast.error).toHaveBeenCalledWith('No se pudieron cargar los productos')
  })
})
