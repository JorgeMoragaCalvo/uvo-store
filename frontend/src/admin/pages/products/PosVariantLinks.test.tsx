import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import PosVariantLinks from '@/admin/pages/products/PosVariantLinks'
import adminApi from '@/admin/services/adminApi'
import type { ProductVariationDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    pos: {
      variantLinks: vi.fn(),
      linkVariant: vi.fn(),
      unlinkVariant: vi.fn(),
      variantCommands: vi.fn(),
      editVariant: vi.fn(),
      adjustVariantStock: vi.fn(),
    },
  },
}))

const talla: ProductVariationDto = {
  id: 11,
  productId: 3,
  sku: 'POL-M',
  price: 9990,
  compareAtPrice: null,
  formattedPrice: '$9.990',
  stock: 5,
  inStock: true,
  weight: null,
  image: null,
  active: true,
  attributes: { Talla: 'M' },
  attributeIds: { Talla: 1 },
  createdAt: '2026-12-01T10:00:00Z',
}

// Los vínculos los carga el editor de variantes y llegan por props (Etapa 1 por rubro).
const linked = { 11: 901 }

describe('PosVariantLinks', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('F4: edita el SKU y el precio de una variante vinculada en UvoPOS', async () => {
    vi.mocked(adminApi.pos.variantCommands).mockResolvedValue([{ variationId: 11, canEdit: true, canAdjustStock: true }])
    vi.mocked(adminApi.pos.editVariant).mockResolvedValue({ lockedFields: [] })
    const onCommand = vi.fn()
    const user = userEvent.setup()
    render(<PosVariantLinks productId={3} variations={[talla]} links={linked} onLinksChange={vi.fn()} onCommand={onCommand} />)

    expect(await screen.findByRole('button', { name: /ajustar stock/i })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /editar en uvopos/i }))
    const price = screen.getByLabelText(/^precio$/i)
    await user.clear(price)
    await user.type(price, '11990')
    await user.click(screen.getByRole('button', { name: /enviar a uvopos/i }))

    expect(adminApi.pos.editVariant).toHaveBeenCalledWith(3, 11, 'POL-M', 11990)
    expect(onCommand).toHaveBeenCalled()
  })

  it('sin conexión v2 o sin permiso no ofrece editar ni ajustar', async () => {
    vi.mocked(adminApi.pos.variantCommands).mockResolvedValue([{ variationId: 11, canEdit: false, canAdjustStock: false }])
    render(<PosVariantLinks productId={3} variations={[talla]} links={linked} onLinksChange={vi.fn()} />)

    expect(await screen.findByRole('button', { name: /desvincular/i })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /editar en uvopos/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /ajustar stock/i })).not.toBeInTheDocument()
  })
})
