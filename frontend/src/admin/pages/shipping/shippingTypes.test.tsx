import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { toast } from 'sonner'
import MethodForm from './MethodForm'
import MethodsList from './MethodsList'
import RateForm from './RateForm'
import RatesList from './RatesList'
import adminApi from '@/admin/services/adminApi'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    shippingMethods: { list: vi.fn(), getById: vi.fn() },
    shippingZones: { list: vi.fn(() => Promise.resolve([{ id: 1, name: 'Zona RM' }])) },
    shippingRates: { list: vi.fn(), getById: vi.fn(), create: vi.fn(), update: vi.fn() },
    shippingCarriers: { available: vi.fn(() => Promise.resolve([])) },
    shippingClosedDates: { list: vi.fn(() => Promise.resolve([])) },
  },
}))

// Como responde el servidor: los tipos en minúsculas (ShippingRateDto y ShippingMethodDto). El panel los esperaba en
// mayúsculas: «Tipo» salía vacío al editar, sin el monto de la tarifa, y las tarifas por peso se listaban en $0.
const METHOD = { id: 1, name: 'Retiro', code: 'retiro', type: 'pickup', credentialsSet: {}, deliveryWeekdays: [], active: true }
const RATE = { id: 5, methodId: 1, methodName: 'Retiro', zoneId: 1, zoneName: 'Zona RM', active: true, sortOrder: 0 }
const FLAT = { ...RATE, name: 'Fija', rateType: 'flat', flatRate: 3990 }
const BY_WEIGHT = { ...RATE, id: 6, name: 'Por kilo', rateType: 'weight_based', baseWeightRate: 2000, weightRatePerKg: 500 }
const FREE = { ...RATE, id: 7, name: 'Sin costo', rateType: 'free' }

beforeAll(() => {
  // jsdom no implementa la captura de puntero que usa el Select de Radix.
  Element.prototype.hasPointerCapture = vi.fn(() => false)
  Element.prototype.scrollIntoView = vi.fn()
})

beforeEach(() => {
  vi.mocked(toast.error).mockClear()
  vi.mocked(adminApi.shippingRates.create).mockReset()
  vi.mocked(adminApi.shippingRates.update).mockReset().mockResolvedValue({} as never)
  vi.mocked(adminApi.shippingMethods.list).mockResolvedValue([METHOD] as never)
  vi.mocked(adminApi.shippingMethods.getById).mockResolvedValue(METHOD as never)
  vi.mocked(adminApi.shippingRates.list).mockResolvedValue([FLAT, BY_WEIGHT, FREE] as never)
})

function renderAt(path: string) {
  render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/rates" element={<RatesList />} />
        <Route path="/rates/new" element={<RateForm />} />
        <Route path="/rates/:id" element={<RateForm />} />
        <Route path="/methods" element={<MethodsList />} />
        <Route path="/methods/:id" element={<MethodForm />} />
        <Route path="*" element={null} />
      </Routes>
    </MemoryRouter>,
  )
}

describe('Tipo de las tarifas', () => {
  it('la lista dice el tipo y el valor de cada una', async () => {
    renderAt('/rates')

    const cells = async (name: string) =>
      within((await screen.findByText(name)).closest('tr')!).getAllByRole('cell').slice(3, 5).map((cell) => cell.textContent)
    expect(await cells('Fija')).toEqual(['Monto fijo', '$3.990'])
    expect(await cells('Por kilo')).toEqual(['Por peso', '$2.000 + $500/kg'])
    expect(await cells('Sin costo')).toEqual(['Gratis', 'Gratis'])
  })

  it('al editar, el tipo viene elegido y se puede cambiar el monto', async () => {
    vi.mocked(adminApi.shippingRates.getById).mockResolvedValue(FLAT as never)
    const user = userEvent.setup()
    renderAt('/rates/5')

    expect(await screen.findByRole('combobox', { name: 'Tipo de tarifa' })).toHaveTextContent('Monto fijo')
    const amount = screen.getByLabelText('Monto')
    expect(amount).toHaveValue(3990)
    await user.clear(amount)
    await user.type(amount, '4500')
    await user.click(screen.getByRole('button', { name: 'Guardar' }))

    expect(adminApi.shippingRates.update).toHaveBeenCalledWith(5, expect.objectContaining({ rateType: 'flat', flatRate: 4500 }))
  })

  it('al editar una por peso, muestra su costo base y por kilo', async () => {
    vi.mocked(adminApi.shippingRates.getById).mockResolvedValue(BY_WEIGHT as never)
    renderAt('/rates/6')

    expect(await screen.findByLabelText('Costo base')).toHaveValue(2000)
    expect(screen.getByLabelText('Costo por kg adicional')).toHaveValue(500)
  })
})

// Se enviaba sin ellos, y el aviso solo decía «No se pudo guardar la tarifa».
describe('Tarifa nueva sin método o sin zona', () => {
  it('dice qué falta y no la envía', async () => {
    const user = userEvent.setup()
    renderAt('/rates/new')
    await user.type(await screen.findByLabelText('Nombre'), 'Despacho')

    await user.click(screen.getByRole('button', { name: 'Guardar' }))
    expect(toast.error).toHaveBeenLastCalledWith('Elige el método y la zona de la tarifa')

    await user.click(screen.getByRole('combobox', { name: 'Método' }))
    await user.click(await screen.findByRole('option', { name: 'Retiro' }))
    await user.click(screen.getByRole('button', { name: 'Guardar' }))
    expect(toast.error).toHaveBeenLastCalledWith('Elige la zona de la tarifa')
    expect(adminApi.shippingRates.create).not.toHaveBeenCalled()
  })
})

describe('Tipo de los métodos de envío', () => {
  it('la lista dice el tipo', async () => {
    renderAt('/methods')

    expect(await screen.findByRole('cell', { name: 'Retiro en tienda' })).toBeInTheDocument()
  })

  it('al editar un retiro, el tipo viene elegido y los textos hablan de retirar', async () => {
    renderAt('/methods/1')

    expect(await screen.findByRole('combobox', { name: 'Tipo' })).toHaveTextContent('Retiro en tienda')
    expect(screen.getByText('Día de retiro')).toBeInTheDocument()
    expect(screen.getByLabelText('Descripción')).toHaveAccessibleDescription(/la dirección y el horario de retiro/i)
  })
})
