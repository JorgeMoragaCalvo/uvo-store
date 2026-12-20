import { useState } from 'react'
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { toast } from 'sonner'
import BusinessTypeCard from './BusinessTypeCard'
import adminApi from '@/admin/services/adminApi'
import { useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import type { BusinessTypeDto } from '@/admin/types/admin'
import { BUSINESS_TYPES } from '@/utils/businessTypes'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: { businessType: { update: vi.fn(), addSuggestions: vi.fn() } },
}))

const OTHER: BusinessTypeDto = { businessType: 'OTHER', attributes: [], filters: [], benefits: [] }
const APPAREL: BusinessTypeDto = {
  businessType: 'APPAREL',
  attributes: [
    {
      name: 'Talla',
      existing: true,
      values: [
        { value: 'XS', colorHex: null },
        { value: 'XL', colorHex: null },
      ],
    },
    { name: 'Color', existing: false, values: [{ value: 'Rojo', colorHex: '#d32f2f' }] },
  ],
  filters: ['Material'],
  benefits: [],
}
const APPAREL_DONE: BusinessTypeDto = { ...APPAREL, attributes: [], filters: [] }

function Harness({ initial }: { initial: BusinessTypeDto }) {
  const [business, setBusiness] = useState(initial)
  return <BusinessTypeCard business={business} onChange={setBusiness} />
}

function renderCard(initial: BusinessTypeDto, permissions = ['settings.manage', 'products.manage']) {
  useAdminAuthStore.setState({ token: 'jwt', user: { id: 1, name: 'Admin', email: 'admin@test.local', permissions } })
  return render(<Harness initial={initial} />)
}

// Etapa 4 por rubro. Elegir el rubro de la tienda y agregar lo que sugiere su plantilla.
describe('BusinessTypeCard', () => {
  beforeAll(() => {
    // El Select de Radix usa estas APIs del puntero y del scroll, que jsdom no implementa.
    Element.prototype.hasPointerCapture ??= () => false
    Element.prototype.releasePointerCapture ??= () => {}
    Element.prototype.scrollIntoView ??= () => {}
  })

  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('saves the type as soon as it is picked, and then offers its suggestions without adding them', async () => {
    vi.mocked(adminApi.businessType.update).mockResolvedValue(APPAREL)
    const user = userEvent.setup()
    renderCard(OTHER)
    expect(screen.getByText('«Otro» no trae sugerencias.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Agregar lo sugerido' })).not.toBeInTheDocument()

    await user.click(screen.getByRole('combobox', { name: 'Rubro de la tienda' }))
    const listbox = await screen.findByRole('listbox')
    expect(within(listbox).getAllByRole('option')).toHaveLength(BUSINESS_TYPES.length)
    await user.click(within(listbox).getByRole('option', { name: 'Vestuario' }))

    expect(adminApi.businessType.update).toHaveBeenCalledWith({ businessType: 'APPAREL' })
    expect(await screen.findByRole('button', { name: 'Agregar lo sugerido' })).toBeInTheDocument()
    expect(toast.success).toHaveBeenCalledWith('Rubro guardado: Vestuario')
    expect(adminApi.businessType.addSuggestions).not.toHaveBeenCalled()
  })

  it('shows exactly what will be added, and «Cancelar» adds nothing', async () => {
    const user = userEvent.setup()
    renderCard(APPAREL)

    await user.click(screen.getByRole('button', { name: 'Agregar lo sugerido' }))
    const dialog = await screen.findByRole('dialog', { name: 'Lo sugerido para Vestuario' })
    const [size, color] = within(dialog).getAllByRole('listitem')
    expect(size).toHaveTextContent('Talla (ya lo tienes; se le agregan valores): XSXL')
    expect(color).toHaveTextContent('Color: Rojo')
    expect(within(dialog).getByText('Material')).toBeInTheDocument()

    await user.click(within(dialog).getByRole('button', { name: 'Cancelar' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(adminApi.businessType.addSuggestions).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: 'Agregar lo sugerido' })).toHaveFocus()
  })

  it('adds it, says the store has everything, and moves the focus there', async () => {
    vi.mocked(adminApi.businessType.addSuggestions).mockResolvedValue(APPAREL_DONE)
    const user = userEvent.setup()
    renderCard(APPAREL)

    await user.click(screen.getByRole('button', { name: 'Agregar lo sugerido' }))
    await user.click(await screen.findByRole('button', { name: 'Agregar' }))

    const status = await screen.findByText('Tu tienda ya tiene todo lo sugerido para Vestuario.')
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    await waitFor(() => expect(status).toHaveFocus())
    expect(toast.success).toHaveBeenCalledWith('Se agregó lo sugerido para Vestuario')
    expect(screen.queryByRole('button', { name: 'Agregar lo sugerido' })).not.toBeInTheDocument()
  })

  it('keeps the dialog open with the reason when it fails', async () => {
    vi.mocked(adminApi.businessType.addSuggestions).mockRejectedValue({ message: 'Sin conexión' })
    const user = userEvent.setup()
    renderCard(APPAREL)

    await user.click(screen.getByRole('button', { name: 'Agregar lo sugerido' }))
    await user.click(await screen.findByRole('button', { name: 'Agregar' }))

    await waitFor(() => expect(toast.error).toHaveBeenCalledWith('Sin conexión'))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('says that an attribute without values is for the store to fill', async () => {
    const user = userEvent.setup()
    renderCard({ ...APPAREL, businessType: 'COSMETICS', attributes: [{ name: 'Tono', existing: false, values: [] }] })

    await user.click(screen.getByRole('button', { name: 'Agregar lo sugerido' }))
    expect(await screen.findByRole('listitem')).toHaveTextContent('Tono: sin valores: los agregas tú en «Atributos»')
  })

  it('follows the permissions: the type needs settings.manage, and adding needs products.manage', () => {
    const { unmount } = renderCard(APPAREL, ['settings.manage'])
    expect(screen.getByRole('combobox', { name: 'Rubro de la tienda' })).toBeEnabled()
    expect(screen.queryByRole('button', { name: 'Agregar lo sugerido' })).not.toBeInTheDocument()
    unmount()

    renderCard(APPAREL, ['products.manage'])
    expect(screen.getByRole('combobox', { name: 'Rubro de la tienda' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Agregar lo sugerido' })).toBeEnabled()
  })
})
