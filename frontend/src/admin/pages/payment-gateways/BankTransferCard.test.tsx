import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import BankTransferCard from './BankTransferCard'
import adminApi from '@/admin/services/adminApi'
import type { BankTransfer } from '@/types/api'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    bankTransfer: { get: vi.fn(), update: vi.fn(), institutions: vi.fn() },
  },
}))

const GROUPS = [
  { name: 'Bancos', institutions: ['Banco de Chile', 'Banco Santander', 'BancoEstado'] },
  { name: 'Cooperativas y prepago', institutions: ['Coopeuch', 'Mercado Pago'] },
]

function transfer(bankName: string | null): BankTransfer {
  return {
    enabled: false,
    holderName: 'Comercial Ejemplo SpA',
    holderRut: '76123456-0',
    bankName,
    accountType: 'VISTA',
    accountTypeLabel: 'Cuenta vista',
    accountNumber: '12345678',
    noticeEmail: 'pagos@ejemplo.cl',
    instructions: null,
    paymentWindowHours: 48,
  }
}

/** Lo que el panel mandó en el último «Guardar». */
function savedBankName(): string {
  const calls = vi.mocked(adminApi.bankTransfer.update).mock.calls
  return calls[calls.length - 1][0].bankName
}

/**
 * El banco de la transferencia se elige de una lista, para que el comprador no lea un nombre mal escrito; «Otro» deja
 * escribir el que no esté.
 */
describe('BankTransferCard: banco o institución', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.bankTransfer.institutions).mockResolvedValue(GROUPS)
  })

  it('offers the institutions in their groups, plus «Otro»', async () => {
    vi.mocked(adminApi.bankTransfer.get).mockResolvedValue(transfer(null))
    render(<BankTransferCard />)

    const select = await screen.findByLabelText('Banco o institución')
    expect(select).toHaveValue('')
    expect(within(select).getByRole('group', { name: 'Bancos' })).toBeInTheDocument()
    expect(within(select).getByRole('group', { name: 'Cooperativas y prepago' })).toBeInTheDocument()
    expect(within(select).getByRole('option', { name: 'Mercado Pago' })).toBeInTheDocument()
    expect(within(select).getByRole('option', { name: 'Otro (escribir el nombre)' })).toBeInTheDocument()
    expect(screen.queryByLabelText('Nombre del banco o institución')).not.toBeInTheDocument()
  })

  it('saves the institution chosen from the list', async () => {
    vi.mocked(adminApi.bankTransfer.get).mockResolvedValue(transfer(null))
    vi.mocked(adminApi.bankTransfer.update).mockResolvedValue(transfer('BancoEstado'))
    const user = userEvent.setup()
    render(<BankTransferCard />)

    await user.selectOptions(await screen.findByLabelText('Banco o institución'), 'BancoEstado')
    await user.click(screen.getByRole('button', { name: 'Guardar' }))

    await waitFor(() => expect(savedBankName()).toBe('BancoEstado'))
    expect(screen.getByLabelText('Banco o institución')).toHaveValue('BancoEstado')
  })

  it('lets the store write a name with «Otro», and selects it if the backend recognizes it', async () => {
    vi.mocked(adminApi.bankTransfer.get).mockResolvedValue(transfer(null))
    // El backend guarda el nombre de la lista aunque se haya escrito a mano.
    vi.mocked(adminApi.bankTransfer.update).mockResolvedValue(transfer('Banco Santander'))
    const user = userEvent.setup()
    render(<BankTransferCard />)

    await user.selectOptions(await screen.findByLabelText('Banco o institución'), 'Otro (escribir el nombre)')
    await user.type(screen.getByLabelText('Nombre del banco o institución'), 'banco santander')
    await user.click(screen.getByRole('button', { name: 'Guardar' }))

    await waitFor(() => expect(savedBankName()).toBe('banco santander'))
    expect(screen.getByLabelText('Banco o institución')).toHaveValue('Banco Santander')
    expect(screen.queryByLabelText('Nombre del banco o institución')).not.toBeInTheDocument()
  })

  it('opens a saved name outside the list as «Otro» with its text', async () => {
    vi.mocked(adminApi.bankTransfer.get).mockResolvedValue(transfer('Caja Ejemplo'))
    render(<BankTransferCard />)

    expect(await screen.findByLabelText('Banco o institución')).toHaveValue('__other__')
    expect(screen.getByLabelText('Nombre del banco o institución')).toHaveValue('Caja Ejemplo')
  })

  // La tarjeta desaparecía: parecía que la tienda no tenía el pago manual.
  it('stays in place and lets the store retry when it does not load', async () => {
    vi.mocked(adminApi.bankTransfer.get).mockReset().mockRejectedValueOnce(new Error('500')).mockResolvedValue(transfer('BancoEstado'))
    render(<BankTransferCard />)

    expect(await screen.findByText('No se pudo cargar la transferencia bancaria.')).toBeInTheDocument()
    expect(screen.getByText('Transferencia bancaria')).toBeInTheDocument()
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Guardar' })).not.toBeInTheDocument()

    await userEvent.setup().click(screen.getByRole('button', { name: 'Reintentar' }))

    expect(await screen.findByLabelText('Banco o institución')).toHaveValue('BancoEstado')
  })

  it('falls back to a text field when the list does not load', async () => {
    vi.mocked(adminApi.bankTransfer.institutions).mockRejectedValue(new Error('500'))
    vi.mocked(adminApi.bankTransfer.get).mockResolvedValue(transfer('BancoEstado'))
    render(<BankTransferCard />)

    const field = await screen.findByLabelText('Banco o institución')
    expect(field.tagName).toBe('INPUT')
    expect(field).toHaveValue('BancoEstado')
  })
})
