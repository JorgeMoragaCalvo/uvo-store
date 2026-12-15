import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { toast } from 'sonner'
import AttributesPage from './AttributesPage'
import adminApi from '@/admin/services/adminApi'
import { useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import type { Attribute } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    attributes: {
      list: vi.fn(),
      create: vi.fn(),
      update: vi.fn(),
      delete: vi.fn(),
      createValue: vi.fn(),
      updateValue: vi.fn(),
      deleteValue: vi.fn(),
    },
  },
}))

function value(attributeId: number, id: number, text: string, sortOrder: number, colorHex: string | null = null) {
  return { id, attributeId, value: text, slug: text.toLowerCase(), colorHex, sortOrder }
}

const color: Attribute = {
  id: 2,
  name: 'Color',
  slug: 'color',
  type: 'swatch',
  values: [value(2, 21, 'Rojo', 1, '#d32f2f')],
}
const talla: Attribute = {
  id: 1,
  name: 'Talla',
  slug: 'talla',
  type: 'button',
  values: [value(1, 11, 'S', 1), value(1, 12, 'M', 2), value(1, 13, 'L', 3)],
}

function renderPage(permissions = ['products.view', 'products.manage']) {
  useAdminAuthStore.setState({ token: 'jwt', user: { id: 1, name: 'Admin', email: 'admin@test.local', permissions } })
  return render(<AttributesPage />)
}

function card(name: string) {
  return screen.getByRole('heading', { name }).closest('[data-slot="card"]') as HTMLElement
}

describe('AttributesPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.attributes.list).mockResolvedValue([color, talla])
  })

  it('lists each attribute with its type and its values in order', async () => {
    renderPage()

    expect(await screen.findByRole('heading', { name: 'Talla' })).toBeInTheDocument()
    expect(within(card('Color')).getByText('Color', { selector: '[data-slot="badge"]' })).toBeInTheDocument()
    expect(within(card('Talla')).getByText('Botones')).toBeInTheDocument()
    expect(within(card('Color')).getByText('#d32f2f')).toBeInTheDocument()
    const rows = within(card('Talla')).getAllByRole('row').slice(1)
    expect(rows.map((row) => row.textContent)).toEqual(['S', 'M', 'L'])
  })

  it('creates an attribute with the chosen type', async () => {
    const material: Attribute = { id: 3, name: 'Material', slug: 'material', type: 'select', values: [] }
    vi.mocked(adminApi.attributes.create).mockResolvedValue(material)
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Nuevo atributo' }))
    const dialog = screen.getByRole('dialog', { name: 'Nuevo atributo' })
    await user.type(within(dialog).getByLabelText('Nombre'), 'Material')
    await user.click(within(dialog).getByRole('radio', { name: /lista/i }))
    await user.click(within(dialog).getByRole('button', { name: 'Guardar' }))

    expect(adminApi.attributes.create).toHaveBeenCalledWith({ name: 'Material', type: 'select' })
    expect(await screen.findByRole('heading', { name: 'Material' })).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('keeps the dialog open with the server message when the name is taken', async () => {
    vi.mocked(adminApi.attributes.create).mockRejectedValue({ message: 'Ya existe un atributo «Talla».' })
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Nuevo atributo' }))
    await user.type(screen.getByLabelText('Nombre'), 'Talla')
    await user.click(screen.getByRole('button', { name: 'Guardar' }))

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Ya existe un atributo «Talla».'))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('asks for the color of a new value only in a Color attribute, and sends it', async () => {
    vi.mocked(adminApi.attributes.createValue).mockResolvedValue({
      ...color,
      values: [...color.values, value(2, 22, 'Azul', 2, '#1565c0')],
    })
    const user = userEvent.setup()
    renderPage()

    await screen.findByRole('heading', { name: 'Talla' })
    expect(within(card('Talla')).queryByLabelText('Color')).not.toBeInTheDocument()
    const colorCard = card('Color')
    await user.type(within(colorCard).getByLabelText('Nuevo valor de Color'), 'Azul')
    // Un <input type="color"> no se escribe: se cambia su valor.
    fireEvent.change(within(colorCard).getByLabelText('Color'), { target: { value: '#1565c0' } })
    await user.click(within(colorCard).getByRole('button', { name: 'Agregar valor' }))

    expect(adminApi.attributes.createValue).toHaveBeenCalledWith(2, {
      value: 'Azul',
      colorHex: '#1565c0',
    })
    expect(await within(colorCard).findByText('Azul')).toBeInTheDocument()
  })

  it('sends no color for a value of a Botones attribute', async () => {
    vi.mocked(adminApi.attributes.createValue).mockResolvedValue({
      ...talla,
      values: [...talla.values, value(1, 14, 'XL', 4)],
    })
    const user = userEvent.setup()
    renderPage()

    await user.type(await screen.findByLabelText('Nuevo valor de Talla'), 'XL')
    await user.click(within(card('Talla')).getByRole('button', { name: 'Agregar valor' }))

    expect(adminApi.attributes.createValue).toHaveBeenCalledWith(1, { value: 'XL', colorHex: null })
  })

  it('moves a value down by rewriting only the positions that changed', async () => {
    vi.mocked(adminApi.attributes.updateValue)
      .mockResolvedValueOnce(talla)
      .mockResolvedValueOnce({
        ...talla,
        values: [value(1, 11, 'S', 2), value(1, 12, 'M', 1), value(1, 13, 'L', 3)],
      })
    const user = userEvent.setup()
    renderPage()

    expect(await screen.findByRole('button', { name: 'Subir S' })).toBeDisabled()
    await user.click(screen.getByRole('button', { name: 'Bajar S' }))

    await waitFor(() => expect(adminApi.attributes.updateValue).toHaveBeenCalledTimes(2))
    expect(adminApi.attributes.updateValue).toHaveBeenNthCalledWith(1, 12, { value: 'M', colorHex: null, sortOrder: 1 })
    expect(adminApi.attributes.updateValue).toHaveBeenNthCalledWith(2, 11, { value: 'S', colorHex: null, sortOrder: 2 })
    await waitFor(() =>
      expect(within(card('Talla')).getAllByRole('row').slice(1).map((row) => row.textContent)).toEqual(['M', 'S', 'L']),
    )
  })

  it('edits a value in a dialog', async () => {
    vi.mocked(adminApi.attributes.updateValue).mockResolvedValue({
      ...talla,
      values: [value(1, 11, 'Small', 1), talla.values[1], talla.values[2]],
    })
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Editar S' }))
    const input = within(screen.getByRole('dialog', { name: 'Editar valor' })).getByLabelText('Valor')
    await user.clear(input)
    await user.type(input, 'Small')
    await user.click(screen.getByRole('button', { name: 'Guardar' }))

    expect(adminApi.attributes.updateValue).toHaveBeenCalledWith(11, { value: 'Small', colorHex: null })
    expect(await within(card('Talla')).findByText('Small')).toBeInTheDocument()
  })

  it('explains why a value in use cannot be deleted', async () => {
    vi.mocked(adminApi.attributes.deleteValue).mockRejectedValue({
      message: 'El valor «M» lo usan 3 variantes: no se puede eliminar. Si ya no lo vendes, desactiva esas variantes.',
    })
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Eliminar M' }))
    await user.click(screen.getByRole('button', { name: 'Eliminar' }))

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith(expect.stringMatching(/lo usan 3 variantes/)))
    expect(within(card('Talla')).getByText('M')).toBeInTheDocument()
  })

  it('deletes an attribute after confirming and returns focus to the title', async () => {
    vi.mocked(adminApi.attributes.delete).mockResolvedValue(undefined)
    const user = userEvent.setup()
    renderPage()

    await user.click(await screen.findByRole('button', { name: 'Eliminar el atributo Color' }))
    await user.click(screen.getByRole('button', { name: 'Eliminar' }))

    expect(adminApi.attributes.delete).toHaveBeenCalledWith(2)
    await waitFor(() => expect(screen.queryByRole('heading', { name: 'Color' })).not.toBeInTheDocument())
    await waitFor(() => expect(screen.getByRole('heading', { name: 'Atributos' })).toHaveFocus())
  })

  it('only lets someone with products.manage change anything', async () => {
    renderPage(['products.view'])

    expect(await screen.findByRole('heading', { name: 'Talla' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Nuevo atributo' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /editar/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /eliminar/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Agregar valor' })).not.toBeInTheDocument()
  })
})
