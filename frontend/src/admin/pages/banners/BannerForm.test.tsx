import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import BannerForm from './BannerForm'
import adminApi from '@/admin/services/adminApi'
import type { HomeBannerDto } from '@/admin/types/admin'

vi.mock('react-router-dom', async (importOriginal) => {
  const actual = await importOriginal<typeof import('react-router-dom')>()
  return { ...actual, useNavigate: () => vi.fn() }
})

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    banners: {
      getById: vi.fn(),
      create: vi.fn(),
      update: vi.fn(),
    },
  },
}))

function renderForm(initialEntry = '/admin/banners/new') {
  return render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <Routes>
        <Route path="/admin/banners/new" element={<BannerForm />} />
        <Route path="/admin/banners/:id/edit" element={<BannerForm />} />
      </Routes>
    </MemoryRouter>,
  )
}

const SAVED: HomeBannerDto = {
  id: 5,
  title: 'Temporada',
  subtitle: null,
  description: null,
  image: 'http://demo.localhost/uploads/banners/escritorio.png',
  mobileImage: null,
  ctaText: null,
  ctaLink: null,
  ctaNewTab: false,
  ctaSecondaryText: null,
  ctaSecondaryLink: null,
  textPosition: 'left',
  textColor: 'light',
  overlayColor: '#000000',
  overlayOpacity: 40,
  active: true,
  sortOrder: 0,
}

const png = (name: string) => new File(['png'], name, { type: 'image/png' })

// Exactos: los botones «?» de al lado se llaman «Ayuda: Imagen (desktop)» y «Ayuda: Imagen (mobile)».
const desktopInput = () => screen.getByLabelText('Imagen (desktop)', { exact: true })
const mobileInput = () => screen.getByLabelText('Imagen (mobile, opcional)', { exact: true })

describe('BannerForm: medidas recomendadas de las imágenes', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('describes the desktop and mobile inputs with their recommended size', () => {
    renderForm()

    expect(desktopInput()).toHaveAccessibleDescription('Recomendado: 1920×840 px (16:7), WebP o JPG, hasta 300 KB.')
    expect(mobileInput()).toHaveAccessibleDescription('Recomendado: 1080×810 px (4:3), WebP o JPG, hasta 200 KB.')
  })

  it('explains the mobile image with «?»', async () => {
    const user = userEvent.setup()
    renderForm()

    await user.click(screen.getByRole('button', { name: 'Ayuda: Imagen (mobile)' }))

    expect(await screen.findByText(/menos de 640 px de ancho/)).toBeInTheDocument()
  })

  it('keeps the recommendation after the missing-image error, which is read first', async () => {
    const user = userEvent.setup()
    renderForm()

    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    expect(screen.getByRole('alert')).toHaveTextContent('La imagen es obligatoria')
    expect(desktopInput()).toHaveAccessibleDescription(
      'La imagen es obligatoria Recomendado: 1920×840 px (16:7), WebP o JPG, hasta 300 KB.',
    )
    expect(adminApi.banners.create).not.toHaveBeenCalled()
  })
})

describe('BannerForm: vista previa antes de guardar', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.banners.create).mockResolvedValue(SAVED)
  })

  it('shows the chosen desktop image, and after «Quitar» it is still required', async () => {
    const user = userEvent.setup()
    renderForm()

    await user.upload(desktopInput(), png('banner.png'))
    expect(screen.getByRole('img', { name: 'Vista previa de banner.png' })).toBeInTheDocument()
    expect(screen.getByText('Imagen nueva, sin guardar.')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Quitar banner.png' }))
    expect(screen.queryByRole('img', { name: 'Vista previa de banner.png' })).not.toBeInTheDocument()
    // El campo se rehace vacío: lo que se ve es lo que se sube.
    expect((desktopInput() as HTMLInputElement).files).toHaveLength(0)

    await user.click(screen.getByRole('button', { name: /^guardar$/i }))
    expect(screen.getByRole('alert')).toHaveTextContent('La imagen es obligatoria')
    expect(adminApi.banners.create).not.toHaveBeenCalled()
  })

  it('sends both chosen images', async () => {
    const user = userEvent.setup()
    renderForm()
    const desktop = png('escritorio.png')
    const mobile = png('celular.png')

    await user.upload(desktopInput(), desktop)
    await user.upload(mobileInput(), mobile)
    expect(screen.getByRole('img', { name: 'Vista previa de escritorio.png' })).toBeInTheDocument()
    expect(screen.getByRole('img', { name: 'Vista previa de celular.png' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    const [data] = vi.mocked(adminApi.banners.create).mock.calls[0]
    expect(data.get('newImage')).toBe(desktop)
    expect(data.get('newMobileImage')).toBe(mobile)
  })

  it('removing the mobile image keeps the desktop one and sends only that', async () => {
    const user = userEvent.setup()
    renderForm()
    const desktop = png('escritorio.png')

    await user.upload(desktopInput(), desktop)
    await user.upload(mobileInput(), png('celular.png'))
    await user.click(screen.getByRole('button', { name: 'Quitar celular.png' }))

    expect(screen.getByRole('img', { name: 'Vista previa de escritorio.png' })).toBeInTheDocument()
    expect(screen.queryByRole('img', { name: 'Vista previa de celular.png' })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /^guardar$/i }))

    const [data] = vi.mocked(adminApi.banners.create).mock.calls[0]
    expect(data.get('newImage')).toBe(desktop)
    expect(data.has('newMobileImage')).toBe(false)
  })

  it('when editing, says a new desktop image replaces the saved one', async () => {
    vi.mocked(adminApi.banners.getById).mockResolvedValue(SAVED)
    const user = userEvent.setup()
    renderForm('/admin/banners/5/edit')

    await user.upload(await screen.findByLabelText('Reemplazar imagen (desktop)', { exact: true }), png('nueva.png'))
    expect(screen.getByText('Reemplaza a la imagen actual al guardar.')).toBeInTheDocument()

    // Sin mobile guardada, la mobile elegida es nueva.
    await user.upload(mobileInput(), png('celular.png'))
    expect(screen.getByText('Imagen nueva, sin guardar.')).toBeInTheDocument()
  })
})
