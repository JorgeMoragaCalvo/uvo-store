import { useState } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { toast } from 'sonner'
import VariationsEditor from './VariationsEditor'
import adminApi from '@/admin/services/adminApi'
import type { Attribute, ProductDto, ProductImageDto, ProductVariationDto } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    attributes: { list: vi.fn(), createValue: vi.fn() },
    pos: {
      variantLinks: vi.fn(),
      linkVariant: vi.fn(),
      unlinkVariant: vi.fn(),
      // F4: lo que cada variante vinculada permite pedir a UvoPOS (PosVariantLinks).
      variantCommands: vi.fn(() => Promise.resolve([])),
    },
    products: { variations: { create: vi.fn(), update: vi.fn(), delete: vi.fn() } },
  },
}))

function value(attributeId: number, id: number, text: string, colorHex: string | null = null, sortOrder = 1) {
  return { id, attributeId, value: text, slug: text.toLowerCase(), colorHex, sortOrder }
}

// El servidor los lista por nombre: Color antes que Talla.
const color: Attribute = {
  id: 2,
  name: 'Color',
  slug: 'color',
  type: 'swatch',
  values: [value(2, 21, 'Rojo', '#d32f2f', 1), value(2, 22, 'Azul', '#1565c0', 2)],
}
const talla: Attribute = {
  id: 1,
  name: 'Talla',
  slug: 'talla',
  type: 'button',
  values: [value(1, 11, 'S', null, 1), value(1, 12, 'M', null, 2), value(1, 13, 'L', null, 3)],
}
const material: Attribute = { id: 3, name: 'Material', slug: 'material', type: 'select', values: [value(3, 31, 'Algodón')] }

const images: ProductImageDto[] = [
  { id: 50, url: 'http://demo.localhost/uploads/portada.png', thumbnail: '', alt: null, isFeatured: true },
  { id: 51, url: 'http://demo.localhost/uploads/rojo.png', thumbnail: '', alt: null, isFeatured: false },
]

function variation(id: number, colorId: number, tallaId: number, overrides: Partial<ProductVariationDto> = {}): ProductVariationDto {
  const colorName = color.values.find((v) => v.id === colorId)!.value
  const tallaName = talla.values.find((v) => v.id === tallaId)!.value
  return {
    id,
    productId: 7,
    sku: `POL-${colorName}-${tallaName}`.toUpperCase(),
    price: 9990,
    compareAtPrice: null,
    formattedPrice: '$9.990',
    stock: 5,
    inStock: true,
    weight: null,
    image: null,
    active: true,
    attributes: { Color: colorName, Talla: tallaName },
    attributeIds: { color: colorId, talla: tallaId },
    createdAt: '2026-01-01T00:00:00Z',
    ...overrides,
  }
}

function productWith(variations: ProductVariationDto[]): ProductDto {
  return { id: 7, productType: 'variable', variations } as ProductDto
}

const onChange = vi.fn()

// El editor recibe las variantes del formulario: aquí el arnés hace de formulario.
function Harness({ initial }: { initial: ProductVariationDto[] }) {
  const [variations, setVariations] = useState(initial)
  return (
    <VariationsEditor
      productId={7}
      variations={variations}
      images={images}
      onVariationsChange={(next) => {
        onChange(next)
        setVariations(next)
      }}
    />
  )
}

function renderEditor(initial: ProductVariationDto[] = []) {
  return render(
    <MemoryRouter>
      <Harness initial={initial} />
    </MemoryRouter>,
  )
}

describe('VariationsEditor', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.attributes.list).mockResolvedValue([color, talla])
    vi.mocked(adminApi.pos.variantLinks).mockResolvedValue([])
  })

  it('sends the merchant to «Atributos» when the store has none', async () => {
    vi.mocked(adminApi.attributes.list).mockResolvedValue([])
    renderEditor()

    expect(await screen.findByRole('link', { name: 'Atributos' })).toHaveAttribute('href', '/admin/attributes')
  })

  // Decía «Todavía no tienes atributos» y mandaba a crearlos otra vez.
  it('says so when the attributes do not load, and lets the merchant retry', async () => {
    vi.mocked(adminApi.attributes.list).mockReset().mockRejectedValueOnce({ message: 'timeout' }).mockResolvedValue([color, talla])
    renderEditor([variation(1, 21, 11)])

    expect(await screen.findByText('No se pudieron cargar los atributos.')).toBeInTheDocument()
    expect(screen.queryByText(/Todavía no tienes atributos/)).not.toBeInTheDocument()
    // Las variantes siguen ahí: editarlas no depende de los atributos.
    expect(screen.getByDisplayValue('POL-ROJO-S')).toBeInTheDocument()

    await userEvent.setup().click(screen.getByRole('button', { name: 'Reintentar' }))

    // Y quedan marcados los valores que ya usan, como en una carga normal.
    expect(await screen.findByRole('checkbox', { name: 'Rojo' })).toBeChecked()
    expect(screen.getByRole('checkbox', { name: 'S' })).toBeChecked()
    expect(screen.getByRole('checkbox', { name: 'Azul' })).not.toBeChecked()
    // Reintentar los atributos no vuelve a pedir los vínculos.
    expect(adminApi.pos.variantLinks).toHaveBeenCalledTimes(1)
  })

  it('generates only the combinations that are missing, one request each', async () => {
    const existing = variation(100, 21, 12)
    let created = [existing]
    vi.mocked(adminApi.products.variations.create).mockImplementation(async (_id, request) => {
      const combo = request.attributeValueIdsByAttributeId!
      created = [...created, variation(200 + created.length, combo[2], combo[1], { price: request.price! })]
      return productWith(created)
    })
    const user = userEvent.setup()
    renderEditor([existing])

    // Lo que ya usan las variantes viene marcado.
    expect(await screen.findByRole('checkbox', { name: 'Rojo' })).toBeChecked()
    expect(screen.getByRole('checkbox', { name: 'M' })).toBeChecked()
    await user.click(screen.getByRole('checkbox', { name: 'Azul' }))
    await user.click(screen.getByRole('checkbox', { name: 'S' }))
    await user.type(screen.getByLabelText('Precio de las variantes nuevas'), '9990')
    await user.click(screen.getByRole('button', { name: 'Generar 3 combinaciones' }))

    await waitFor(() => expect(adminApi.products.variations.create).toHaveBeenCalledTimes(3))
    const combos = vi.mocked(adminApi.products.variations.create).mock.calls.map(([, request]) => request)
    expect(combos).toEqual([
      { attributeValueIdsByAttributeId: { 2: 21, 1: 11 }, price: 9990, stock: 0 },
      { attributeValueIdsByAttributeId: { 2: 22, 1: 11 }, price: 9990, stock: 0 },
      { attributeValueIdsByAttributeId: { 2: 22, 1: 12 }, price: 9990, stock: 0 },
    ])
    expect(toast.success).toHaveBeenCalledWith('Se crearon 3 variantes')
    expect(await screen.findByLabelText('Precio de Azul / M')).toBeInTheDocument()
    expect(screen.getByText('Todas las combinaciones elegidas ya existen.')).toBeInTheDocument()
  })

  it('stops at the first failure and says how many were created', async () => {
    vi.mocked(adminApi.products.variations.create)
      .mockResolvedValueOnce(productWith([variation(201, 21, 11)]))
      .mockRejectedValueOnce({ message: 'El SKU POL-AZUL-S ya está en uso.' })
    const user = userEvent.setup()
    renderEditor()

    await user.click(await screen.findByRole('checkbox', { name: 'Rojo' }))
    await user.click(screen.getByRole('checkbox', { name: 'Azul' }))
    await user.click(screen.getByRole('checkbox', { name: 'S' }))
    await user.type(screen.getByLabelText('Precio de las variantes nuevas'), '5000')
    await user.click(screen.getByRole('button', { name: 'Generar 2 combinaciones' }))

    await waitFor(() =>
      expect(toast.error).toHaveBeenCalledWith('Se creó 1 variante. El SKU POL-AZUL-S ya está en uso.'),
    )
    expect(adminApi.products.variations.create).toHaveBeenCalledTimes(2)
  })

  it('asks for a price before generating', async () => {
    const user = userEvent.setup()
    renderEditor()

    await user.click(await screen.findByRole('checkbox', { name: 'Rojo' }))
    await user.click(screen.getByRole('button', { name: 'Generar 1 combinación' }))

    expect(toast.error).toHaveBeenCalledWith('Indica el precio de las variantes nuevas: debe ser mayor que 0')
    expect(adminApi.products.variations.create).not.toHaveBeenCalled()
  })

  it(`refuses more than 100 combinations`, async () => {
    const many = (attributeId: number, count: number) =>
      Array.from({ length: count }, (_, index) => value(attributeId, attributeId * 100 + index, `V${attributeId}-${index}`))
    vi.mocked(adminApi.attributes.list).mockResolvedValue([
      { ...color, type: 'button', values: many(2, 10) },
      { ...talla, values: many(1, 11) },
    ])
    renderEditor()

    await screen.findByRole('checkbox', { name: 'V1-0' })
    screen.getAllByRole('checkbox').forEach((checkbox) => fireEvent.click(checkbox))

    expect(screen.getByText(/son 110 combinaciones: el máximo es 100/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /generar 110 combinaciones/i })).toBeDisabled()
  })

  it('keeps the attributes fixed once the product has variants', async () => {
    vi.mocked(adminApi.attributes.list).mockResolvedValue([color, material, talla])
    renderEditor([variation(100, 21, 12)])

    expect(await screen.findByText(/las variantes de este producto usan color y talla/i)).toBeInTheDocument()
    expect(screen.queryByRole('group', { name: 'Material' })).not.toBeInTheDocument()
    expect(screen.getByRole('group', { name: 'Color' })).toBeInTheDocument()
  })

  it('creates a value right there and marks it', async () => {
    const verde = value(2, 23, 'Verde', '#2e7d32', 3)
    vi.mocked(adminApi.attributes.createValue).mockResolvedValue({ ...color, values: [...color.values, verde] })
    const user = userEvent.setup()
    renderEditor()

    await user.type(await screen.findByLabelText('Nuevo valor de Color'), 'Verde')
    await user.click(screen.getAllByRole('button', { name: 'Agregar valor' })[0])

    expect(adminApi.attributes.createValue).toHaveBeenCalledWith(2, { value: 'Verde', colorHex: '#000000' })
    expect(await screen.findByRole('checkbox', { name: 'Verde' })).toBeChecked()
  })

  it('enables «Guardar» only when the row changed, and sends the whole row', async () => {
    const row = variation(100, 21, 12)
    vi.mocked(adminApi.products.variations.update).mockResolvedValue(
      productWith([{ ...row, price: 12000, image: images[1].url }]),
    )
    const user = userEvent.setup()
    renderEditor([row])

    const save = await screen.findByRole('button', { name: 'Guardar Rojo / M' })
    expect(save).toBeDisabled()
    const price = screen.getByLabelText('Precio de Rojo / M')
    await user.clear(price)
    await user.type(price, '12000')
    await user.selectOptions(screen.getByLabelText('Foto de Rojo / M'), 'Foto 2')
    expect(save).toBeEnabled()
    await user.click(save)

    expect(adminApi.products.variations.update).toHaveBeenCalledWith(7, 100, {
      sku: 'POL-ROJO-M',
      price: 12000,
      stock: 5,
      compareAtPrice: null,
      weight: null,
      imageId: 51,
      active: true,
    })
    await waitFor(() => expect(save).toBeDisabled())
    expect(screen.getByLabelText('Foto de Rojo / M')).toHaveValue('51')
  })

  it('locks SKU, price and stock of a variant linked to UvoPOS and sends them empty', async () => {
    vi.mocked(adminApi.pos.variantLinks).mockResolvedValue([{ variationId: 100, posProductId: 555 }])
    const row = variation(100, 21, 12)
    vi.mocked(adminApi.products.variations.update).mockResolvedValue(productWith([{ ...row, compareAtPrice: 15000 }]))
    const user = userEvent.setup()
    renderEditor([row])

    await waitFor(() => expect(screen.getByLabelText('Precio de Rojo / M')).toBeDisabled())
    expect(screen.getByLabelText('SKU de Rojo / M')).toBeDisabled()
    expect(screen.getByLabelText('Stock de Rojo / M')).toBeDisabled()
    expect(screen.getByText('Producto del POS 555')).toBeInTheDocument()

    await user.type(screen.getByLabelText('Precio normal de Rojo / M'), '15000')
    await user.click(screen.getByRole('button', { name: 'Guardar Rojo / M' }))

    expect(adminApi.products.variations.update).toHaveBeenCalledWith(7, 100, expect.objectContaining({
      sku: null,
      price: null,
      stock: null,
      compareAtPrice: 15000,
    }))
  })

  // Se veían como no vinculadas, con sus campos abiertos, y vincular de nuevo una cambiaba su Producto del POS.
  it('keeps SKU, price and stock locked until it knows which variants are linked', async () => {
    vi.mocked(adminApi.pos.variantLinks)
      .mockReset()
      .mockRejectedValueOnce({ message: 'timeout' })
      .mockResolvedValue([{ variationId: 100, posProductId: 555 }])
    const row = variation(100, 21, 12)
    const other = variation(101, 22, 12)
    vi.mocked(adminApi.products.variations.update).mockResolvedValue(productWith([{ ...row, compareAtPrice: 15000 }, other]))
    const user = userEvent.setup()
    renderEditor([row, other])

    const notice = /^No se pudo saber qué variantes están vinculadas a UvoPOS/
    expect(await screen.findByText(notice)).toBeInTheDocument()
    for (const label of ['Rojo / M', 'Azul / M']) {
      expect(screen.getByLabelText(`SKU de ${label}`)).toBeDisabled()
      expect(screen.getByLabelText(`Precio de ${label}`)).toBeDisabled()
      expect(screen.getByLabelText(`Stock de ${label}`)).toBeDisabled()
    }
    expect(screen.getByLabelText('Precio de Rojo / M')).toHaveAccessibleDescription(notice)
    expect(screen.queryByRole('button', { name: 'Vincular' })).not.toBeInTheDocument()

    // Lo que es de la tienda se puede guardar: lo demás va vacío, y el servidor lo conserva.
    await user.type(screen.getByLabelText('Precio normal de Rojo / M'), '15000')
    await user.click(screen.getByRole('button', { name: 'Guardar Rojo / M' }))
    expect(adminApi.products.variations.update).toHaveBeenCalledWith(7, 100, expect.objectContaining({
      sku: null,
      price: null,
      stock: null,
      compareAtPrice: 15000,
    }))

    await user.click(screen.getByRole('button', { name: 'Reintentar' }))

    expect(await screen.findByText('Producto del POS 555')).toBeInTheDocument()
    expect(screen.getByLabelText('Precio de Rojo / M')).toBeDisabled()
    expect(screen.getByLabelText('Precio de Azul / M')).toBeEnabled()
    expect(screen.queryByText(notice)).not.toBeInTheDocument()
    expect(adminApi.attributes.list).toHaveBeenCalledTimes(1)
  })

  it('does not show the variants as unlinked while it is still asking', async () => {
    vi.mocked(adminApi.pos.variantLinks).mockReset().mockReturnValue(new Promise(() => {}))
    renderEditor([variation(100, 21, 12)])

    expect(await screen.findByLabelText('Precio de Rojo / M')).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Vincular' })).not.toBeInTheDocument()
  })

  it('unlocks the fields when the variant is unlinked from UvoPOS', async () => {
    vi.mocked(adminApi.pos.variantLinks).mockResolvedValue([{ variationId: 100, posProductId: 555 }])
    vi.mocked(adminApi.pos.unlinkVariant).mockResolvedValue(undefined)
    const user = userEvent.setup()
    renderEditor([variation(100, 21, 12)])

    await waitFor(() => expect(screen.getByLabelText('Precio de Rojo / M')).toBeDisabled())
    await user.click(screen.getByRole('button', { name: 'Desvincular' }))

    await waitFor(() => expect(screen.getByLabelText('Precio de Rojo / M')).toBeEnabled())
  })

  it('deletes a variant after confirming, and returns focus to the heading', async () => {
    vi.mocked(adminApi.products.variations.delete).mockResolvedValue(undefined)
    const user = userEvent.setup()
    renderEditor([variation(100, 21, 12), variation(101, 22, 12)])

    await user.click(await screen.findByRole('button', { name: 'Eliminar Rojo / M' }))
    expect(adminApi.products.variations.delete).not.toHaveBeenCalled()
    await user.click(screen.getByRole('button', { name: 'Eliminar' }))

    expect(adminApi.products.variations.delete).toHaveBeenCalledWith(7, 100)
    await waitFor(() => expect(screen.queryByLabelText('Precio de Rojo / M')).not.toBeInTheDocument())
    expect(onChange).toHaveBeenLastCalledWith([expect.objectContaining({ id: 101 })])
    await waitFor(() => expect(screen.getByRole('heading', { name: 'Variantes' })).toHaveFocus())
  })

  it('shows the server message when a variant with sales cannot be deleted', async () => {
    vi.mocked(adminApi.products.variations.delete).mockRejectedValue({
      message: 'Esta variante tiene ventas: desactívala en lugar de eliminarla.',
    })
    const user = userEvent.setup()
    renderEditor([variation(100, 21, 12)])

    await user.click(await screen.findByRole('button', { name: 'Eliminar Rojo / M' }))
    await user.click(screen.getByRole('button', { name: 'Eliminar' }))

    await waitFor(() =>
      expect(toast.error).toHaveBeenCalledWith('Esta variante tiene ventas: desactívala en lugar de eliminarla.'),
    )
    expect(screen.getByLabelText('Precio de Rojo / M')).toBeInTheDocument()
  })

  it('lists the rows in the order of the values, whatever order the server sends', async () => {
    // Al guardar una fila el servidor puede devolverla al final: la tabla no debe saltar.
    renderEditor([variation(100, 22, 13), variation(101, 21, 13), variation(102, 22, 11), variation(103, 21, 11)])

    await screen.findByLabelText('Precio de Rojo / S')
    const order = screen.getAllByLabelText(/^Precio de (?!las)/).map((input) => input.getAttribute('aria-label'))
    expect(order).toEqual(['Precio de Rojo / S', 'Precio de Rojo / L', 'Precio de Azul / S', 'Precio de Azul / L'])
    // Las cuatro combinaciones elegidas ya existen.
    expect(screen.getByRole('button', { name: 'Generar combinaciones' })).toBeDisabled()
  })
})
