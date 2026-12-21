import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import MailSettings from './MailSettings'
import adminApi from '@/admin/services/adminApi'
import { useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import type { StoreMail } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    mail: { get: vi.fn(), update: vi.fn(), test: vi.fn(), contract: vi.fn(), cancel: vi.fn() },
  },
}))

const FREE_OFF = {
  enabled: false,
  available: false,
  excluded: false,
  monthlyLimit: 300,
  usedThisMonth: 0,
  limitReached: false,
}

const PLAN = { id: 4, code: 'basico', name: 'Básico', monthlyQuota: 500, monthlyPrice: 4990, active: true }

function mail(overrides: Partial<StoreMail> = {}): StoreMail {
  return {
    mode: 'NONE',
    smtpHost: null,
    smtpPort: null,
    smtpSecurity: null,
    smtpUsername: null,
    smtpPasswordSet: false,
    fromEmail: null,
    fromName: null,
    replyTo: null,
    sendSaleDocument: true,
    senderDomain: null,
    subscription: null,
    period: '2026-12',
    usedThisMonth: 0,
    plans: [PLAN],
    platformAvailable: true,
    localRelayAllowed: false,
    freeService: FREE_OFF,
    ...overrides,
  }
}

function signIn(permissions: string[]) {
  useAdminAuthStore.setState({
    token: 't',
    user: { id: 1, name: 'Admin', email: 'admin@test.local', permissions },
  })
}

describe('MailSettings', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    signIn(['settings.view', 'settings.manage'])
  })

  it('avisa que sin servicio los compradores no reciben correos', async () => {
    vi.mocked(adminApi.mail.get).mockResolvedValue(mail())
    render(<MailSettings />)

    expect(await screen.findByRole('alert')).toHaveTextContent('no tiene servicio de correo')
    expect(screen.getByRole('button', { name: 'Enviarme un correo de prueba' })).toBeDisabled()
  })

  it('con el correo gratuito encendido, la tienda sin servicio lo usa y puede probarlo', async () => {
    vi.mocked(adminApi.mail.get).mockResolvedValue(
      mail({ freeService: { ...FREE_OFF, enabled: true, available: true, usedThisMonth: 12 } }),
    )
    render(<MailSettings />)

    expect(await screen.findByLabelText(/Servicio gratuito de la plataforma/)).toBeChecked()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByText(/12 de 300 correos/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Enviarme un correo de prueba' })).toBeEnabled()
  })

  it('avisa cuando la tienda llegó al límite gratuito del mes', async () => {
    vi.mocked(adminApi.mail.get).mockResolvedValue(
      mail({ freeService: { ...FREE_OFF, enabled: true, available: true, usedThisMonth: 300, limitReached: true } }),
    )
    render(<MailSettings />)

    expect(await screen.findByRole('alert')).toHaveTextContent('Llegaste al límite de 300 correos gratuitos')
  })

  it('avisa cuando la plataforma excluyó a la tienda del correo gratuito', async () => {
    vi.mocked(adminApi.mail.get).mockResolvedValue(
      mail({ freeService: { ...FREE_OFF, enabled: true, excluded: true } }),
    )
    render(<MailSettings />)

    expect(await screen.findByRole('alert')).toHaveTextContent('desactivó el servicio de correo gratuito')
    expect(screen.getByLabelText(/Sin servicio de correo/)).toBeChecked()
  })

  it('guarda el SMTP propio sin rellenar la contraseña guardada', async () => {
    vi.mocked(adminApi.mail.get).mockResolvedValue(
      mail({
        mode: 'OWN_SMTP',
        smtpHost: 'smtp.tienda.cl',
        smtpPort: 587,
        smtpSecurity: 'STARTTLS',
        smtpUsername: 'ventas@tienda.cl',
        smtpPasswordSet: true,
        fromEmail: 'ventas@tienda.cl',
      }),
    )
    vi.mocked(adminApi.mail.update).mockImplementation(async (body) => mail({ ...body, smtpPasswordSet: true }))
    render(<MailSettings />)

    const password = await screen.findByLabelText('Contraseña')
    expect(password).toHaveValue('')
    expect(password).toHaveAttribute('placeholder', 'Guardada (escribe otra para cambiarla)')
    await userEvent.click(screen.getByRole('button', { name: 'Guardar' }))

    expect(adminApi.mail.update).toHaveBeenCalledWith(
      expect.objectContaining({ mode: 'OWN_SMTP', smtpHost: 'smtp.tienda.cl', smtpPassword: '' }),
    )
  })

  it('contrata un plan tras confirmar y muestra el consumo', async () => {
    vi.mocked(adminApi.mail.get).mockResolvedValue(mail())
    vi.mocked(adminApi.mail.contract).mockResolvedValue(
      mail({
        mode: 'PLATFORM',
        usedThisMonth: 12,
        subscription: {
          id: 1,
          planId: 4,
          planName: 'Básico',
          monthlyQuota: 500,
          monthlyPrice: 4990,
          status: 'ACTIVE',
          startedAt: '2026-12-01T00:00:00Z',
          cancelledAt: null,
          endsAt: null,
        },
      }),
    )
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    render(<MailSettings />)

    await userEvent.click(await screen.findByRole('button', { name: 'Contratar el plan Básico' }))

    expect(adminApi.mail.contract).toHaveBeenCalledWith(4)
    expect(await screen.findByText(/12 de 500 correos/)).toBeInTheDocument()
    expect(screen.getByText('Tu plan actual')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('sin permiso de cambiar ajustes no ofrece guardar ni contratar', async () => {
    signIn(['settings.view'])
    vi.mocked(adminApi.mail.get).mockResolvedValue(mail())
    render(<MailSettings />)

    expect(await screen.findByText('Básico')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Guardar' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Contratar/ })).not.toBeInTheDocument()
  })
})
