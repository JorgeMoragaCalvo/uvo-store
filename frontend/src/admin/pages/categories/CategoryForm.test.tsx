import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import CategoryForm from './CategoryForm'
import adminApi from '@/admin/services/adminApi'
import type { CategoryDto } from '@/admin/types/admin'

const navigateMock = vi.fn()

vi.mock('react-router-dom', async (importOriginal) => {
  const actual = await importOriginal<typeof import('react-router-dom')>()
  return { ...actual, useNavigate: () => navigateMock }
})

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    categories: {
      list: vi.fn(),
      getById: vi.fn(),
      create: vi.fn(),
      update: vi.fn(),
      removeImage: vi.fn(),
      removeSizeGuide: vi.fn(),
      posLink: vi.fn(() => Promise.resolve({ linked: false, canPublish: false, status: null, error: null })),
      publishToPos: vi.fn(),
    },
    products: {
      posCapabilities: vi.fn(() => Promise.resolve({ createProducts: false, createCategories: false, adjustStock: false })),
    },
  },
}))

function category(id: number, name: string, parentId: number | null = null): CategoryDto {
  return {
    id,
    name,
    slug: name.toLowerCase(),
    description: null,
    image: null,
    parentId,
    active: true,
    sortOrder: 0,
    parent: null,
    children: [],
    sizeGuideImage: null,
    sizeGuideText: null,
    productsCount: 0,
  }
}

// Padre ← Hija ← Nieta, y Otra sin relación.
const PADRE = category(1, 'Padre')
const HIJA = category(2, 'Hija', 1)
const NIETA = category(3, 'Nieta', 2)
const OTRA = category(4, 'Otra')

function renderForm(initialEntry: string) {
  return render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <Routes>
        <Route path="/admin/categories/new" element={<CategoryForm />} />
        <Route path="/admin/categories/:id/edit" element={<CategoryForm />} />
      </Routes>
    </MemoryRouter>,
  )
}

async function openParentSelect(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('combobox', { name: 'Categoría padre' }))
  return screen.findByRole('listbox')
}

describe('CategoryForm', () => {
  beforeAll(() => {
    // El Select de Radix usa estas APIs del puntero y del scroll, que jsdom no implementa.
    Element.prototype.hasPointerCapture ??= () => false
    Element.prototype.releasePointerCapture ??= () => {}
    Element.prototype.scrollIntoView ??= () => {}
  })

  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.categories.list).mockResolvedValue([PADRE, HIJA, NIETA, OTRA])
  })

  it('explica «Categoría padre» y «Orden» con el botón «?» y se cierra con Esc', async () => {
    const user = userEvent.setup()
    renderForm('/admin/categories/new')

    await user.click(screen.getByRole('button', { name: 'Ayuda: Categoría padre' }))
    expect(await screen.findByText('Ejemplo: «Labiales» con padre «Maquillaje».')).toBeInTheDocument()
    await user.keyboard('{Escape}')
    expect(screen.queryByText('Ejemplo: «Labiales» con padre «Maquillaje».')).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Ayuda: Orden' }))
    expect(await screen.findByText(/el número más bajo va primero/)).toBeInTheDocument()
    await user.keyboard('{Escape}')
    expect(screen.queryByText(/el número más bajo va primero/)).not.toBeInTheDocument()
  })

  it('el botón «?» no envía el formulario', async () => {
    const user = userEvent.setup()
    renderForm('/admin/categories/new')

    await user.click(screen.getByRole('button', { name: 'Ayuda: Orden' }))

    expect(adminApi.categories.create).not.toHaveBeenCalled()
  })

  it('«Sin categoría padre» quita el padre al guardar', async () => {
    vi.mocked(adminApi.categories.getById).mockResolvedValue(HIJA)
    vi.mocked(adminApi.categories.update).mockResolvedValue({ ...HIJA, parentId: null })
    const user = userEvent.setup()
    renderForm('/admin/categories/2/edit')

    const listbox = await openParentSelect(user)
    await user.click(within(listbox).getByRole('option', { name: 'Sin categoría padre' }))
    await user.click(screen.getByRole('button', { name: 'Guardar' }))

    expect(adminApi.categories.update).toHaveBeenCalledTimes(1)
    const [id, data] = vi.mocked(adminApi.categories.update).mock.calls[0]
    expect(id).toBe(2)
    expect(data.has('parentId')).toBe(false)
    expect(navigateMock).toHaveBeenCalledWith('/admin/categories')
  })

  it('al editar no ofrece como padre la propia categoría ni sus subcategorías', async () => {
    vi.mocked(adminApi.categories.getById).mockResolvedValue(PADRE)
    const user = userEvent.setup()
    renderForm('/admin/categories/1/edit')

    const listbox = await openParentSelect(user)
    const options = within(listbox).getAllByRole('option').map((option) => option.textContent)

    expect(options).toEqual(['Sin categoría padre', 'Otra'])
  })

  it('una categoría nueva puede tener como padre cualquier categoría', async () => {
    const user = userEvent.setup()
    renderForm('/admin/categories/new')

    // La lista de categorías llega después del primer render.
    await vi.waitFor(() => expect(adminApi.categories.list).toHaveBeenCalled())
    const listbox = await openParentSelect(user)
    const options = within(listbox).getAllByRole('option').map((option) => option.textContent)

    expect(options).toEqual(['Sin categoría padre', 'Padre', 'Hija', 'Nieta', 'Otra'])
  })

  it('muestra la medida recomendada bajo el campo de imagen y la explica con «?»', async () => {
    const user = userEvent.setup()
    renderForm('/admin/categories/new')

    expect(screen.getByLabelText(/^imagen$/i)).toHaveAccessibleDescription('Recomendado: 300×300 px, WebP o JPG, hasta 50 KB.')

    await user.click(screen.getByRole('button', { name: 'Ayuda: Imagen de la categoría' }))
    expect(await screen.findByText(/círculo pequeño en la portada/)).toBeInTheDocument()
  })

  it('muestra la imagen elegida en círculo, como en la portada, y «Quitar» la descarta', async () => {
    vi.mocked(adminApi.categories.create).mockResolvedValue(PADRE)
    const user = userEvent.setup()
    renderForm('/admin/categories/new')

    await user.upload(screen.getByLabelText(/^imagen$/i), new File(['png'], 'icono.png', { type: 'image/png' }))
    expect(screen.getByRole('img', { name: 'Vista previa de icono.png' })).toHaveClass('rounded-full')
    expect(screen.getByText('Imagen nueva, sin guardar.')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Quitar icono.png' }))
    expect(screen.queryByRole('img', { name: 'Vista previa de icono.png' })).not.toBeInTheDocument()
    await user.type(screen.getByLabelText('Nombre'), 'Mujer')
    await user.click(screen.getByRole('button', { name: 'Guardar' }))

    const [data] = vi.mocked(adminApi.categories.create).mock.calls[0]
    expect(data.has('image')).toBe(false)
  })

  it('al editar, dice que la imagen elegida reemplaza a la guardada', async () => {
    vi.mocked(adminApi.categories.getById).mockResolvedValue({ ...PADRE, image: 'http://demo.localhost/uploads/categories/a.png' })
    const user = userEvent.setup()
    renderForm('/admin/categories/1/edit')

    await user.upload(await screen.findByLabelText('Reemplazar imagen'), new File(['png'], 'icono.png', { type: 'image/png' }))

    expect(screen.getByText('Reemplaza a la imagen actual al guardar.')).toBeInTheDocument()
    // «Quitar imagen» sigue siendo el de la guardada.
    expect(screen.getByRole('button', { name: 'Quitar imagen' })).toBeInTheDocument()
  })

  // Etapa 5 por rubro.
  describe('guía de tallas', () => {
    const GUIA = 'http://demo.localhost/uploads/size-guides/a.png'
    const archivo = () => new File(['png'], 'tallas.png', { type: 'image/png' })

    it('se sube con sus indicaciones, que se habilitan al elegir la imagen', async () => {
      vi.mocked(adminApi.categories.create).mockResolvedValue(PADRE)
      const user = userEvent.setup()
      renderForm('/admin/categories/new')

      const indicaciones = screen.getByLabelText('Indicaciones (opcional)')
      expect(indicaciones).toBeDisabled()
      expect(indicaciones).toHaveAccessibleDescription('Primero elige la imagen de la guía.')

      const imagen = archivo()
      await user.upload(screen.getByLabelText('Imagen de la guía'), imagen)
      await user.type(indicaciones, 'Elige la mayor.')
      await user.type(screen.getByLabelText('Nombre'), 'Mujer')
      await user.click(screen.getByRole('button', { name: 'Guardar' }))

      const [data] = vi.mocked(adminApi.categories.create).mock.calls[0]
      expect(data.get('sizeGuideImage')).toBe(imagen)
      expect(data.get('sizeGuideText')).toBe('Elige la mayor.')
      // La guía no es la imagen de la categoría.
      expect(data.has('image')).toBe(false)
    })

    it('se ve entera antes de guardar; al quitarla, las indicaciones se deshabilitan y no se envían', async () => {
      vi.mocked(adminApi.categories.create).mockResolvedValue(PADRE)
      const user = userEvent.setup()
      renderForm('/admin/categories/new')

      await user.upload(screen.getByLabelText('Imagen de la guía'), archivo())
      expect(screen.getByRole('img', { name: 'Vista previa de tallas.png' })).toHaveClass('object-contain')
      expect(screen.getByText('Guía nueva, sin guardar.')).toBeInTheDocument()
      const indicaciones = screen.getByLabelText('Indicaciones (opcional)')
      await user.type(indicaciones, 'Elige la mayor.')

      await user.click(screen.getByRole('button', { name: 'Quitar tallas.png' }))
      expect(screen.queryByRole('img', { name: 'Vista previa de tallas.png' })).not.toBeInTheDocument()
      expect(indicaciones).toBeDisabled()
      await user.type(screen.getByLabelText('Nombre'), 'Mujer')
      await user.click(screen.getByRole('button', { name: 'Guardar' }))

      const [data] = vi.mocked(adminApi.categories.create).mock.calls[0]
      expect(data.has('sizeGuideImage')).toBe(false)
      expect(data.get('sizeGuideText')).toBe('')
    })

    it('al editar, dice que la guía elegida reemplaza a la guardada', async () => {
      vi.mocked(adminApi.categories.getById).mockResolvedValue({ ...PADRE, sizeGuideImage: GUIA })
      const user = userEvent.setup()
      renderForm('/admin/categories/1/edit')

      await user.upload(await screen.findByLabelText('Reemplazar imagen de la guía'), archivo())

      expect(screen.getByText('Reemplaza a la guía actual al guardar.')).toBeInTheDocument()
    })

    it('al editar muestra la guardada, y guardar sin tocarla manda sus indicaciones sin archivo', async () => {
      vi.mocked(adminApi.categories.getById).mockResolvedValue({ ...PADRE, sizeGuideImage: GUIA, sizeGuideText: 'Elige la mayor.' })
      vi.mocked(adminApi.categories.update).mockResolvedValue(PADRE)
      const user = userEvent.setup()
      renderForm('/admin/categories/1/edit')

      expect(await screen.findByRole('img', { name: 'Guía de tallas actual' })).toHaveAttribute('src', GUIA)
      expect(screen.getByLabelText('Indicaciones (opcional)')).toHaveValue('Elige la mayor.')
      await user.click(screen.getByRole('button', { name: 'Guardar' }))

      const [, data] = vi.mocked(adminApi.categories.update).mock.calls[0]
      expect(data.has('sizeGuideImage')).toBe(false)
      expect(data.get('sizeGuideText')).toBe('Elige la mayor.')
    })

    it('«Quitar guía» borra la imagen y las indicaciones', async () => {
      vi.mocked(adminApi.categories.getById).mockResolvedValue({ ...PADRE, sizeGuideImage: GUIA, sizeGuideText: 'Elige la mayor.' })
      vi.mocked(adminApi.categories.removeSizeGuide).mockResolvedValue(PADRE)
      const user = userEvent.setup()
      renderForm('/admin/categories/1/edit')

      await user.click(await screen.findByRole('button', { name: 'Quitar guía' }))

      expect(adminApi.categories.removeSizeGuide).toHaveBeenCalledWith(1)
      expect(screen.queryByRole('img', { name: 'Guía de tallas actual' })).not.toBeInTheDocument()
      expect(screen.getByLabelText('Indicaciones (opcional)')).toHaveValue('')
    })

    it('sin guía propia dice de qué categoría la hereda: la más cercana que tenga', async () => {
      vi.mocked(adminApi.categories.list).mockResolvedValue([{ ...PADRE, sizeGuideImage: GUIA }, HIJA, NIETA, OTRA])
      vi.mocked(adminApi.categories.getById).mockResolvedValue(NIETA)
      const user = userEvent.setup()
      renderForm('/admin/categories/3/edit')

      // Nieta ← Hija (sin guía) ← Padre (con guía).
      const heredada = 'Usa la guía de «Padre». Si subes una aquí, la reemplaza en esta categoría.'
      expect(await screen.findByText(heredada)).toBeInTheDocument()

      const listbox = await openParentSelect(user)
      await user.click(within(listbox).getByRole('option', { name: 'Otra' }))
      expect(screen.queryByText(heredada)).not.toBeInTheDocument()
    })
  })
})
