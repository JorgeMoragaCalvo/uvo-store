import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { toast } from 'sonner'
import PosCommandStatus from './PosCommandStatus'
import adminApi from '@/admin/services/adminApi'
import type { PosPendingCommand } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    products: {
      resolvePosCommand: vi.fn(),
      discardPosCommand: vi.fn(),
    },
  },
}))

function command(overrides: Partial<PosPendingCommand> = {}): PosPendingCommand {
  return {
    id: 9,
    status: 'CONFLICT',
    changes: { price: 1200, name: 'Café de grano' },
    conflict: {
      version: 30,
      fields: { price: { base: 1000, mine: 1200, theirs: 1100 } },
      pending: { name: 'Café de grano' },
    },
    error: null,
    sendFailed: false,
    createdAt: '2026-12-15T10:00:00Z',
    ...overrides,
  }
}

describe('PosCommandStatus', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('in a conflict, shows «Tu cambio» against «Cambio del POS» and sends the choice', async () => {
    const onChange = vi.fn()
    const resolved = { lockedFields: [], commandFields: [], command: null }
    vi.mocked(adminApi.products.resolvePosCommand).mockResolvedValue(resolved)
    const user = userEvent.setup()
    render(<PosCommandStatus productId={7} command={command()} onChange={onChange} />)

    expect(screen.getByText('Conflicto con UvoPOS')).toBeInTheDocument()
    expect(screen.getByText(/también se enviará lo que no chocó: nombre: café de grano/i)).toBeInTheDocument()
    const apply = screen.getByRole('button', { name: /aplicar elección/i })
    // Nunca se elige en silencio: sin elegir, no se puede aplicar.
    expect(apply).toBeDisabled()

    await user.click(screen.getByRole('radio', { name: /tu cambio: \$1\.200/i }))
    expect(screen.getByRole('radio', { name: /cambio del pos: \$1\.100/i })).not.toBeChecked()
    await user.click(apply)

    expect(adminApi.products.resolvePosCommand).toHaveBeenCalledWith(7, 9, { price: 'mine' })
    expect(onChange).toHaveBeenCalledWith(resolved)
    expect(toast.success).toHaveBeenCalledWith('Conflicto resuelto')
  })

  it('shows why UvoPOS rejected a change and lets you discard it', async () => {
    const onChange = vi.fn()
    vi.mocked(adminApi.products.discardPosCommand).mockResolvedValue({ lockedFields: [] })
    const user = userEvent.setup()
    render(
      <PosCommandStatus
        productId={7}
        command={command({ status: 'REJECTED', conflict: null, changes: { sku: 'X-1' }, error: 'HTTP 409 SKU_TAKEN' })}
        onChange={onChange}
      />,
    )

    expect(screen.getByRole('alert')).toHaveTextContent('UvoPOS rechazó el cambio')
    expect(screen.getByText('HTTP 409 SKU_TAKEN')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /descartar/i }))
    expect(adminApi.products.discardPosCommand).toHaveBeenCalledWith(7, 9)
  })

  it('warns when the send gave up', () => {
    render(
      <PosCommandStatus
        productId={7}
        command={command({ status: 'PENDING', conflict: null, changes: { price: 1200 }, sendFailed: true })}
        onChange={vi.fn()}
      />,
    )
    expect(screen.getByRole('status')).toHaveTextContent(/no se pudo enviar a uvopos/i)
  })
})
