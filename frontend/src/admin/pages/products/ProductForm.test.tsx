import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { toast } from 'sonner'
import ProductForm from './ProductForm'
import adminApi from '@/admin/services/adminApi'
import type { PosOwnedField, ProductDto, ProductImageDto, ProductPricingDto } from '@/admin/types/admin'

const navigateMock = vi.fn()

vi.mock('react-router-dom', async (importOriginal) => {
  const actual = await importOriginal<typeof import('react-router-dom')>()
  return { ...actual, useNavigate: () => navigateMock }
})

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    products: {
      getById: vi.fn(),
      posOwnership: vi.fn(),
      pricing: vi.fn(),
      create: vi.fn(),
      update: vi.fn(),
      removeImage: vi.fn(),
      resolvePosCommand: vi.fn(),
      discardPosCommand: vi.fn(),
      posCapabilities: vi.fn(() => Promise.resolve({ createProducts: false, createCategories: false, adjustStock: false })),
      publishToPos: vi.fn(),
      adjustPosStock: vi.fn(),
    },
    categories: {
      list: vi.fn(),
    },
  },
}))

function image(overrides: Partial<ProductImageDto> = {}): ProductImageDto {
  return {
    id: 10,
    url: 'http://demo.localhost/uploads/products/portada.png',
    thumbnail: 'http://demo.localhost/uploads/products/portada.png',
    alt: 'Producto',
    isFeatured: true,
    ...overrides,
  }
}

function product(overrides: Partial<ProductDto> = {}): ProductDto {
  return {
    id: 7,
    name: 'Producto con foto',
    slug: 'producto-con-foto',
    shortDescription: null,
    description: null,
    productType: 'simple',
    sku: 'SKU-7',
    price: 19990,
    compareAtPrice: null,
    formattedPrice: '$19.990',
    stock: 5,
    inStock: true,
    manageStock: true,
    featuredImage: 'http://demo.localhost/uploads/products/portada.png',
    images: [image()],
    active: true,
    featured: false,
    metaTitle: null,
    metaDescription: null,
    category: null,
    variations: [],
    variationsCount: 0,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
    ...overrides,
  }
}

function pricing(overrides: Partial<ProductPricingDto> = {}): ProductPricingDto {
  return {
    regularPrice: 19990,
    onSale: false,
    salePrice: null,
    discountPercentage: null,
    saleStartsAt: null,
    saleEndsAt: null,
    ...overrides,
  }
}

function renderForm(initialEntry: string) {
  return render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <Routes>
        <Route path="/admin/products/new" element={<ProductForm />} />
        <Route path="/admin/products/:id/edit" element={<ProductForm />} />
      </Routes>
    </MemoryRouter>,
  )
}

// The regression this file exists for: editing a product used to render the gallery read-only, with
// no file inputs at all, and buildFormData dropped the files on the update path — so a wrong photo
// could only be fixed by deleting the product and creating it again.
describe('ProductForm', () => {
  beforeEach(() => {
    navigateMock.mockClear()
    vi.clearAllMocks()
    vi.mocked(adminApi.categories.list).mockResolvedValue([])
    vi.mocked(adminApi.products.posOwnership).mockResolvedValue({ lockedFields: [] })
    vi.mocked(adminApi.products.pricing).mockResolvedValue(pricing())
  })

  it('lets you upload a photo while editing, and sends it in the update', async () => {
    vi.mocked(adminApi.products.getById).mockResolvedValue(product())
    vi.mocked(adminApi.products.update).mockResolvedValue(product())

    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    const galleryInput = await screen.findByLabelText(/añadir a galería/i)
    const file = new File(['bytes'], 'nueva.png', { type: 'image/png' })
    await user.upload(galleryInput, file)
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    expect(adminApi.products.update).toHaveBeenCalledTimes(1)
    const [id, formData] = vi.mocked(adminApi.products.update).mock.calls[0]
    expect(id).toBe(7)
    expect(formData.getAll('images')).toHaveLength(1)
    expect((formData.getAll('images')[0] as File).name).toBe('nueva.png')
  })

  it('offers to replace the featured image when the product already has one', async () => {
    vi.mocked(adminApi.products.getById).mockResolvedValue(product())

    renderForm('/admin/products/7/edit')

    expect(await screen.findByLabelText(/reemplazar destacada/i)).toBeInTheDocument()
    // Exact match: a loose /destacada/i would also hit the "Reemplazar destacada" label.
    expect(screen.getByText('Destacada')).toBeInTheDocument()
  })

  it('removes an image and re-renders the gallery from the response', async () => {
    vi.mocked(adminApi.products.getById).mockResolvedValue(
      product({ images: [image(), image({ id: 11, isFeatured: false })] }),
    )
    vi.mocked(adminApi.products.removeImage).mockResolvedValue(
      product({ images: [image()] }),
    )

    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    const removeButtons = await screen.findAllByRole('button', { name: /quitar/i })
    expect(removeButtons).toHaveLength(2)
    await user.click(removeButtons[1])

    expect(adminApi.products.removeImage).toHaveBeenCalledWith(7, 11)
    await vi.waitFor(() =>
      expect(screen.getAllByRole('button', { name: /quitar/i })).toHaveLength(1),
    )
  })

  it('still sends the files when creating', async () => {
    vi.mocked(adminApi.products.create).mockResolvedValue(product())

    const user = userEvent.setup()
    renderForm('/admin/products/new')

    await user.type(screen.getByLabelText(/^nombre$/i), 'Producto nuevo')
    // Exacto: el botón «?» de al lado se llama «Ayuda: Imagen destacada».
    const featuredInput = screen.getByLabelText(/^imagen destacada$/i)
    await user.upload(featuredInput, new File(['bytes'], 'portada.png', { type: 'image/png' }))
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    const [formData] = vi.mocked(adminApi.products.create).mock.calls[0]
    expect((formData.get('featuredImage') as File).name).toBe('portada.png')
  })

  it('shows the recommended size under each image field and explains it with «?»', async () => {
    const user = userEvent.setup()
    renderForm('/admin/products/new')

    expect(screen.getByLabelText(/^imagen destacada$/i)).toHaveAccessibleDescription(
      'Recomendado: 1200×1200 px (mínimo 800×800), WebP o JPG, hasta 200 KB.',
    )
    expect(screen.getByLabelText(/^galería$/i)).toHaveAccessibleDescription(/^Recomendado: 1200×1200 px/)

    await user.click(screen.getByRole('button', { name: 'Ayuda: Galería' }))
    expect(await screen.findByText(/suman como máximo 25 MB/)).toBeInTheDocument()
  })
})

// POS-2. Lo que gestiona UvoPOS sale bloqueado y no se envía: el backend lo conserva. Reenviar el valor leído
// al cargar la página haría que un stock movido por una venta se rechazara como un cambio que nadie hizo.
describe('ProductForm with a product synced with UvoPOS', () => {
  beforeEach(() => {
    navigateMock.mockClear()
    vi.clearAllMocks()
    vi.mocked(adminApi.categories.list).mockResolvedValue([])
    vi.mocked(adminApi.products.getById).mockResolvedValue(product({ description: 'Del POS' }))
    vi.mocked(adminApi.products.pricing).mockResolvedValue(pricing())
    vi.mocked(adminApi.products.update).mockResolvedValue(product())
  })

  function lock(...fields: PosOwnedField[]) {
    vi.mocked(adminApi.products.posOwnership).mockResolvedValue({ lockedFields: fields })
  }

  async function save() {
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))
    return vi.mocked(adminApi.products.update).mock.calls[0][1]
  }

  it('locks the fields UvoPOS manages and leaves them out of the update', async () => {
    lock('sku', 'price', 'stock', 'manageStock')

    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    const shortDescription = await screen.findByLabelText(/^descripción corta$/i)
    expect(screen.getByLabelText(/^sku$/i)).toBeDisabled()
    expect(screen.getByLabelText(/^precio$/i)).toBeDisabled()
    expect(screen.getByLabelText(/^stock$/i)).toBeDisabled()
    expect(screen.getByRole('switch', { name: /gestionar stock/i })).toBeDisabled()
    expect(screen.getAllByText('Lo gestiona UvoPOS')).toHaveLength(4)
    expect(screen.getByLabelText(/^nombre$/i)).toBeEnabled()

    await user.type(shortDescription, 'Texto comercial')
    const formData = await save()

    for (const field of ['sku', 'price', 'stock', 'manageStock']) {
      expect(formData.has(field), field).toBe(false)
    }
    expect(formData.get('shortDescription')).toBe('Texto comercial')
    expect(formData.get('isFeatured')).toBe('false')
    expect(formData.get('name')).toBe('Producto con foto')
  })

  it('F4: edits name, SKU and price by command when UvoPOS allows it, and sends them', async () => {
    vi.mocked(adminApi.products.posOwnership).mockResolvedValue({
      lockedFields: ['stock', 'manageStock'],
      commandFields: ['name', 'sku', 'price'],
      command: null,
    })

    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    const price = await screen.findByLabelText(/^precio$/i)
    expect(price).toBeEnabled()
    expect(screen.getByLabelText(/^sku$/i)).toBeEnabled()
    expect(screen.getByLabelText(/^stock$/i)).toBeDisabled()
    expect(screen.getAllByText(/se envía a uvopos al guardar/i)).toHaveLength(3)

    await user.clear(price)
    await user.type(price, '21990')
    const formData = await save()

    expect(formData.get('price')).toBe('21990')
    expect(formData.get('name')).toBe('Producto con foto')
    expect(formData.has('stock')).toBe(false)
    expect(toast.success).toHaveBeenCalledWith(expect.stringMatching(/cuando uvopos lo confirma/i))
  })

  it('F6: «Activo» de un producto de UvoPOS se envía al POS o queda bloqueado', async () => {
    vi.mocked(adminApi.products.posOwnership).mockResolvedValue({
      lockedFields: ['stock', 'manageStock'],
      commandFields: ['name', 'sku', 'price', 'active'],
      command: null,
    })
    const user = userEvent.setup()
    const view = renderForm('/admin/products/7/edit')

    const active = await screen.findByRole('switch', { name: /^activo$/i })
    expect(active).toBeEnabled()
    expect(active).toHaveAccessibleDescription(/se envía a uvopos al guardar/i)
    await user.click(active)
    const formData = await save()
    expect(formData.get('active')).toBe('false')

    // Sin poder enviar comandos, el interruptor queda bloqueado: la publicación se cambia en el POS.
    view.unmount()
    vi.mocked(adminApi.products.posOwnership).mockResolvedValue({ lockedFields: ['sku', 'active'] })
    renderForm('/admin/products/7/edit')
    const locked = await screen.findByRole('switch', { name: /^activo$/i })
    expect(locked).toBeDisabled()
    expect(locked).toHaveAccessibleDescription('Lo gestiona UvoPOS')
  })

  it('F4: shows a pending change and locks the fields until UvoPOS answers', async () => {
    vi.mocked(adminApi.products.posOwnership).mockResolvedValue({
      lockedFields: ['name', 'sku', 'price', 'stock', 'manageStock'],
      commandFields: [],
      command: {
        id: 3,
        status: 'PENDING',
        changes: { price: 21990 },
        conflict: null,
        error: null,
        sendFailed: false,
        createdAt: '2026-12-15T10:00:00Z',
      },
    })

    renderForm('/admin/products/7/edit')

    expect(await screen.findByText(/pendiente de sincronizar con uvopos/i)).toBeInTheDocument()
    expect(screen.getByText(/precio: \$21\.990/i)).toBeInTheDocument()
    expect(screen.getByLabelText(/^precio$/i)).toBeDisabled()
  })

  it('S6: adjusts the stock in UvoPOS with a reason, as a movement', async () => {
    vi.mocked(adminApi.products.posOwnership).mockResolvedValue({
      lockedFields: ['stock', 'manageStock'],
      commandFields: [],
      command: null,
      canAdjustStock: true,
    })
    vi.mocked(adminApi.products.adjustPosStock).mockResolvedValue({ lockedFields: ['stock', 'manageStock'] })
    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    await user.click(await screen.findByRole('button', { name: /ajustar stock/i }))
    const units = screen.getByLabelText(/^unidades$/i)
    await user.clear(units)
    await user.type(units, '2')
    await user.selectOptions(screen.getByLabelText(/^motivo$/i), 'OTRO')
    // Con «Otro», la nota es obligatoria.
    expect(screen.getByRole('button', { name: /enviar ajuste/i })).toBeDisabled()
    await user.type(screen.getByLabelText(/^nota$/i), 'Muestra para vitrina')
    await user.click(screen.getByRole('button', { name: /enviar ajuste/i }))

    expect(adminApi.products.adjustPosStock).toHaveBeenCalledWith(7, -2, 'OTRO', 'Muestra para vitrina')
  })

  it('S4: offers to create a store-only product in UvoPOS', async () => {
    vi.mocked(adminApi.products.posOwnership).mockResolvedValue({ lockedFields: [], canPublish: true })
    vi.mocked(adminApi.products.publishToPos).mockResolvedValue({
      lockedFields: [],
      command: {
        id: 4,
        kind: 'PRODUCT_CREATE',
        status: 'PENDING',
        changes: { sku: 'SKU-7', name: 'Producto con foto', price: 19990 },
        conflict: null,
        error: null,
        sendFailed: false,
        createdAt: '2026-12-15T10:00:00Z',
      },
    })
    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    await user.click(await screen.findByRole('button', { name: /crear en uvopos/i }))
    expect(adminApi.products.publishToPos).toHaveBeenCalledWith(7)
    expect(await screen.findByText(/creándose en uvopos/i)).toBeInTheDocument()
  })

  it('S4: when creating, sends the new product to UvoPOS if the box stays ticked', async () => {
    vi.mocked(adminApi.products.posCapabilities).mockResolvedValue({
      createProducts: true,
      createCategories: true,
      adjustStock: true,
    })
    vi.mocked(adminApi.products.create).mockResolvedValue(product({ id: 31 }))
    vi.mocked(adminApi.products.publishToPos).mockResolvedValue({ lockedFields: [] })
    const user = userEvent.setup()
    renderForm('/admin/products/new')

    expect(await screen.findByRole('checkbox', { name: /crear también en uvopos/i })).toBeChecked()
    await user.type(screen.getByLabelText(/^nombre$/i), 'Taza')
    await user.type(screen.getByLabelText(/^precio$/i), '4990')
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    expect(adminApi.products.publishToPos).toHaveBeenCalledWith(31)
  })

  it('locks the name and the description only when their flags are on', async () => {
    lock('name', 'description', 'sku')

    renderForm('/admin/products/7/edit')

    expect(await screen.findByLabelText(/^nombre$/i)).toBeDisabled()
    expect(screen.getByLabelText(/^descripción$/i)).toBeDisabled()
    expect(screen.getByLabelText(/^precio$/i)).toBeEnabled()

    const formData = await save()
    expect(formData.has('name')).toBe(false)
    expect(formData.has('description')).toBe(false)
    expect(formData.get('price')).toBe('19990')
  })

  it('leaves a product without a mapping fully editable', async () => {
    lock()

    renderForm('/admin/products/7/edit')

    expect(await screen.findByLabelText(/^precio$/i)).toBeEnabled()
    expect(screen.queryByText('Lo gestiona UvoPOS')).not.toBeInTheDocument()

    const formData = await save()
    for (const field of ['name', 'description', 'sku', 'price', 'stock', 'manageStock']) {
      expect(formData.has(field), field).toBe(true)
    }
  })

  it('does not ask about UvoPOS when creating a product', async () => {
    renderForm('/admin/products/new')

    expect(await screen.findByLabelText(/^precio$/i)).toBeEnabled()
    expect(adminApi.products.posOwnership).not.toHaveBeenCalled()
  })

  it('shows the backend message when the update is rejected', async () => {
    lock('price')
    const message = 'Este producto se sincroniza con UvoPOS: el precio se cambia en el POS, no en el panel.'
    vi.mocked(adminApi.products.update).mockRejectedValue({ message })

    renderForm('/admin/products/7/edit')
    await screen.findByLabelText(/^precio$/i)
    await save()

    await vi.waitFor(() => expect(toast.error).toHaveBeenCalledWith(message))
  })

  it('falls back to no locks if it cannot ask, and says so', async () => {
    // El backend sigue rechazando los cambios a lo que es del POS; el formulario solo pierde el aviso previo.
    vi.mocked(adminApi.products.posOwnership).mockRejectedValue({ message: 'boom' })

    renderForm('/admin/products/7/edit')

    expect(await screen.findByLabelText(/^precio$/i)).toBeEnabled()
    expect(toast.error).toHaveBeenCalledWith('No se pudo saber qué campos gestiona UvoPOS')
  })
})

// Ofertas desde el panel. El formulario enviaba siempre isOnSale=false, y cargaba como precio normal el
// precio vigente del ProductDto: con una oferta encendida, guardar sin tocar nada habría dejado el precio de
// oferta como precio normal.
describe('ProductForm sale', () => {
  beforeEach(() => {
    navigateMock.mockClear()
    vi.clearAllMocks()
    vi.mocked(adminApi.categories.list).mockResolvedValue([])
    vi.mocked(adminApi.products.posOwnership).mockResolvedValue({ lockedFields: [] })
    vi.mocked(adminApi.products.update).mockResolvedValue(product())
    vi.mocked(adminApi.products.create).mockResolvedValue(product())
  })

  it('loads the regular price from /pricing and keeps it when saving untouched', async () => {
    // El DTO trae el precio vigente (7990); el normal es 10000.
    vi.mocked(adminApi.products.getById).mockResolvedValue(product({ price: 7990, compareAtPrice: 10000 }))
    vi.mocked(adminApi.products.pricing).mockResolvedValue(
      pricing({ regularPrice: 10000, onSale: true, salePrice: 7990, discountPercentage: 20 }),
    )

    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    expect(await screen.findByLabelText(/^precio$/i)).toHaveValue(10000)
    expect(screen.getByRole('switch', { name: /en oferta/i })).toBeChecked()
    expect(screen.getByLabelText(/precio de oferta/i)).toHaveValue(7990)
    expect(screen.getByText('20% de descuento')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    const formData = vi.mocked(adminApi.products.update).mock.calls[0][1]
    expect(formData.get('price')).toBe('10000')
    expect(formData.get('isOnSale')).toBe('true')
    expect(formData.get('salePrice')).toBe('7990')
    // Lo calcula el backend.
    expect(formData.has('discountPercentage')).toBe(false)
  })

  it('shows the stored dates in local time and sends them back as ISO', async () => {
    const endsAt = new Date(2026, 11, 31, 23, 59).toISOString()
    vi.mocked(adminApi.products.getById).mockResolvedValue(product())
    vi.mocked(adminApi.products.pricing).mockResolvedValue(
      pricing({ regularPrice: 10000, onSale: true, salePrice: 7990, saleEndsAt: endsAt }),
    )

    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    expect(await screen.findByLabelText(/^hasta/i)).toHaveValue('2026-12-31T23:59')
    fireEvent.change(screen.getByLabelText(/^desde/i), { target: { value: '2026-12-01T09:00' } })
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    const formData = vi.mocked(adminApi.products.update).mock.calls[0][1]
    expect(formData.get('saleStartsAt')).toBe(new Date(2026, 11, 1, 9, 0).toISOString())
    expect(formData.get('saleEndsAt')).toBe(endsAt)
  })

  it('puts a new product on sale', async () => {
    const user = userEvent.setup()
    renderForm('/admin/products/new')

    await user.type(screen.getByLabelText(/^nombre$/i), 'Producto nuevo')
    await user.type(screen.getByLabelText(/^precio$/i), '10000')
    await user.click(screen.getByRole('switch', { name: /en oferta/i }))
    await user.type(screen.getByLabelText(/precio de oferta/i), '7500')
    expect(screen.getByText('25% de descuento')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    const [formData] = vi.mocked(adminApi.products.create).mock.calls[0]
    expect(formData.get('isOnSale')).toBe('true')
    expect(formData.get('salePrice')).toBe('7500')
    expect(formData.has('saleStartsAt')).toBe(false)
    expect(formData.has('saleEndsAt')).toBe(false)
  })

  it('does not send a sale that could not be charged', async () => {
    const user = userEvent.setup()
    renderForm('/admin/products/new')

    await user.type(screen.getByLabelText(/^nombre$/i), 'Producto nuevo')
    await user.type(screen.getByLabelText(/^precio$/i), '10000')
    await user.click(screen.getByRole('switch', { name: /en oferta/i }))
    await user.type(screen.getByLabelText(/precio de oferta/i), '10000')
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    expect(toast.error).toHaveBeenCalledWith('El precio de oferta debe ser menor que el precio normal')
    expect(adminApi.products.create).not.toHaveBeenCalled()
  })

  it('rejects an end date before the start date', async () => {
    vi.mocked(adminApi.products.getById).mockResolvedValue(product())
    vi.mocked(adminApi.products.pricing).mockResolvedValue(
      pricing({ regularPrice: 10000, onSale: true, salePrice: 7990 }),
    )

    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    fireEvent.change(await screen.findByLabelText(/^desde/i), { target: { value: '2026-12-10T09:00' } })
    fireEvent.change(screen.getByLabelText(/^hasta/i), { target: { value: '2026-12-01T09:00' } })
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    expect(toast.error).toHaveBeenCalledWith('La fecha de término de la oferta debe ser posterior a la de inicio')
    expect(adminApi.products.update).not.toHaveBeenCalled()
  })

  it('keeps a switched-off sale stored without validating it', async () => {
    vi.mocked(adminApi.products.getById).mockResolvedValue(product())
    vi.mocked(adminApi.products.pricing).mockResolvedValue(
      pricing({ regularPrice: 10000, onSale: false, salePrice: 12000 }),
    )

    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    expect(await screen.findByRole('switch', { name: /en oferta/i })).not.toBeChecked()
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    const formData = vi.mocked(adminApi.products.update).mock.calls[0][1]
    expect(formData.get('isOnSale')).toBe('false')
    expect(formData.get('salePrice')).toBe('12000')
  })

  it('explains that a product with variants sets its sale per variant', async () => {
    vi.mocked(adminApi.products.getById).mockResolvedValue(product({ productType: 'variable', price: null }))
    vi.mocked(adminApi.products.pricing).mockResolvedValue(pricing({ regularPrice: 0 }))

    const user = userEvent.setup()
    renderForm('/admin/products/7/edit')

    expect(await screen.findByText(/la oferta de cada variante se define con su precio de comparación/i)).toBeInTheDocument()
    expect(screen.queryByRole('switch', { name: /en oferta/i })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    expect(vi.mocked(adminApi.products.update).mock.calls[0][1].get('isOnSale')).toBe('false')
  })
})
