import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import BannerForm from './BannerForm'
import adminApi from '@/admin/services/adminApi'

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

function renderForm() {
  return render(
    <MemoryRouter initialEntries={['/admin/banners/new']}>
      <Routes>
        <Route path="/admin/banners/new" element={<BannerForm />} />
      </Routes>
    </MemoryRouter>,
  )
}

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
