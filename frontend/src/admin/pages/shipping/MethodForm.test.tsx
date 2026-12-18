import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import MethodForm from './MethodForm'
import adminApi from '@/admin/services/adminApi'

vi.mock('react-router-dom', async (importOriginal) => {
  const actual = await importOriginal<typeof import('react-router-dom')>()
  return { ...actual, useNavigate: () => vi.fn(), useParams: () => ({}) }
})

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    shippingMethods: { getById: vi.fn(), create: vi.fn(), update: vi.fn(), updateCredentials: vi.fn() },
    shippingCarriers: { available: vi.fn() },
  },
}))

/**
 * PROD-12. El formulario no puede ofrecer un transportista que no se puede usar.
 *
 * El desplegable eran dos <SelectItem> escritos a mano, «Chilexpress» y «Correos de Chile», y Correos
 * es un placeholder que siempre devuelve vacío: se podía seleccionar, guardar y activar el método, y el
 * checkout no lo mostraba nunca. El comerciante creía haber habilitado un despacho que no existe. Es la
 * misma forma del fallo que F11 encontró con `isOnSale='false'` y PROD-06 con `sendInvitation='false'`:
 * un control que no hace lo que dice.
 */
function renderForm() {
  return render(
    <MemoryRouter>
      <MethodForm />
    </MemoryRouter>,
  )
}

describe('MethodForm: transportistas', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('disables the carrier switch when no carrier is available', async () => {
    vi.mocked(adminApi.shippingCarriers.available).mockResolvedValue([])
    renderForm()

    await waitFor(() => {
      expect(screen.getByRole('switch', { name: /cotizar automáticamente/i })).toBeDisabled()
    })
    expect(screen.getByText(/no hay transportistas habilitados/i)).toBeInTheDocument()
  })

  it('offers only the carriers the backend reports as available', async () => {
    vi.mocked(adminApi.shippingCarriers.available).mockResolvedValue(['CHILEXPRESS'])
    renderForm()

    await waitFor(() => {
      expect(screen.getByRole('switch', { name: /cotizar automáticamente/i })).toBeEnabled()
    })
    expect(screen.queryByText(/no hay transportistas habilitados/i)).not.toBeInTheDocument()
    // Correos de Chile no aparece por ninguna parte del formulario, ni como opción ni como etiqueta.
    expect(screen.queryByText(/correos de chile/i)).not.toBeInTheDocument()
  })

  it('offers nothing when the carrier list cannot be fetched', async () => {
    // El lado seguro ante un fallo de red: no se ofrece un transportista que no se pudo confirmar.
    vi.mocked(adminApi.shippingCarriers.available).mockRejectedValue(new Error('red caída'))
    renderForm()

    await waitFor(() => {
      expect(screen.getByRole('switch', { name: /cotizar automáticamente/i })).toBeDisabled()
    })
  })
})

// Etapa 5 por rubro. La descripción de un retiro es lo único que le dice al comprador dónde y cuándo ir.
describe('MethodForm: descripción', () => {
  beforeAll(() => {
    // jsdom no implementa la captura de puntero que usa el Select de Radix.
    Element.prototype.hasPointerCapture = vi.fn(() => false)
    Element.prototype.scrollIntoView = vi.fn()
  })

  it('con «Retiro en tienda» pide la dirección y el horario', async () => {
    vi.mocked(adminApi.shippingCarriers.available).mockResolvedValue([])
    const user = userEvent.setup()
    renderForm()
    expect(screen.getByLabelText('Descripción')).toHaveAccessibleDescription(/la ve el comprador en el checkout/i)

    await user.click(screen.getByRole('combobox', { name: 'Tipo' }))
    await user.click(await screen.findByRole('option', { name: 'Retiro en tienda' }))

    expect(screen.getByLabelText('Descripción')).toHaveAccessibleDescription(/la dirección y el horario de retiro/i)
  })
})

// V47.
describe('MethodForm: día de entrega', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(adminApi.shippingCarriers.available).mockResolvedValue([])
  })

  it('viene apagado, y apagado no muestra el calendario', async () => {
    renderForm()

    expect(await screen.findByRole('switch', { name: /elige el día en que lo recibe/i })).not.toBeChecked()
    expect(screen.queryByLabelText('Días de preparación')).not.toBeInTheDocument()
  })

  it('guarda los días de la semana, la preparación, la hora de corte y los días adelante', async () => {
    vi.mocked(adminApi.shippingMethods.create).mockResolvedValue({} as never)
    const user = userEvent.setup()
    renderForm()
    await user.type(screen.getByLabelText('Nombre'), 'Despacho de tortas')
    await user.type(screen.getByLabelText('Código'), 'tortas')

    await user.click(screen.getByRole('switch', { name: /elige el día en que lo recibe/i }))
    const days = screen.getByRole('group', { name: 'Días en que entregas' })
    // De lunes a sábado vienen marcados: se quita el lunes y se suma el domingo.
    await user.click(within(days).getByRole('checkbox', { name: 'Lunes' }))
    await user.click(within(days).getByRole('checkbox', { name: 'Domingo' }))
    await user.clear(screen.getByLabelText('Días de preparación'))
    await user.type(screen.getByLabelText('Días de preparación'), '2')
    await user.type(screen.getByLabelText('Hora de corte (opcional)'), '14:00')
    await user.clear(screen.getByLabelText('Días adelante'))
    await user.type(screen.getByLabelText('Días adelante'), '14')
    await user.click(screen.getByRole('button', { name: 'Guardar' }))

    await waitFor(() =>
      expect(adminApi.shippingMethods.create).toHaveBeenCalledWith(
        expect.objectContaining({
          deliveryDateEnabled: true,
          deliveryWeekdays: ['TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'],
          deliveryLeadDays: 2,
          deliveryCutoffTime: '14:00',
          deliveryWindowDays: 14,
        }),
      ),
    )
  })
})
