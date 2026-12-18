import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import DeliveryOptions from './DeliveryOptions'
import { useCartStore } from '@/stores/useCartStore'
import type { CartLine, CartTotals } from '@/stores/useCartStore'
import type { Product, ShippingOption } from '@/types/api'

vi.mock('@/services/api', () => ({ default: { cart: { calculate: vi.fn(), validate: vi.fn() } } }))

const retiro: ShippingOption = {
  methodId: 2,
  name: 'Retiro en bodega',
  description: null,
  pickup: true,
  cost: 0,
  deliveryTime: 'el mismo día',
  deliveryDates: null,
}

// V47. Un despacho que pide el día: el sábado 13 y el lunes 15 de febrero de 2027.
const despacho: ShippingOption = {
  methodId: 1,
  name: 'Despacho',
  description: null,
  pickup: false,
  cost: 3990,
  deliveryTime: '2-4 días hábiles',
  deliveryDates: ['2027-02-13', '2027-02-15'],
}

function line(id: number, name: string, lineId = id, type: CartLine['type'] = 'product'): CartLine {
  return { id: lineId, type, product: { id, name } as Product, variation: null, quantity: 1 }
}

function show(items: CartLine[], totals: Partial<CartTotals>, deliveryDateError?: string) {
  useCartStore.setState({
    ...useCartStore.getInitialState(),
    items,
    commune: 'Santiago',
    totals: { ...useCartStore.getInitialState().totals, shippingEnabled: true, shippingAvailable: true, ...totals },
  })
  return render(<DeliveryOptions deliveryDateError={deliveryDateError} />)
}

describe('DeliveryOptions', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('no muestra nada si la tienda no cobra envío', () => {
    const { container } = show([line(1, 'Cemento 25 kg')], { shippingEnabled: false, pickupOnlyProductIds: [1] })

    expect(container).toBeEmptyDOMElement()
  })

  it('explica que un producto obliga a retirar todo el pedido', () => {
    show([line(1, 'Cemento 25 kg'), line(2, 'Martillo')], { shippingOptions: [retiro], pickupOnlyProductIds: [1] })

    expect(
      screen.getByText('Cemento 25 kg solo se retira en tienda, así que todo el pedido se retira.'),
    ).toBeInTheDocument()
    expect(screen.getByText('Listo para retirar: el mismo día')).toBeInTheDocument()
    expect(screen.getByText('Gratis')).toBeInTheDocument()
  })

  it('con varios los nombra a todos, y una vez a cada uno', () => {
    show(
      [line(1, 'Cemento 25 kg'), line(3, 'Arena', 31, 'variation'), line(3, 'Arena', 32, 'variation'), line(2, 'Martillo')],
      { shippingOptions: [retiro], pickupOnlyProductIds: [1, 3] },
    )

    expect(
      screen.getByText('Cemento 25 kg y Arena solo se retiran en tienda, así que todo el pedido se retira.'),
    ).toBeInTheDocument()
  })

  it('si todo el carrito es de retiro, no habla de un resto', () => {
    show([line(1, 'Cemento 25 kg')], { shippingOptions: [retiro], pickupOnlyProductIds: [1] })

    expect(screen.getByText('Cemento 25 kg solo se retira en tienda.')).toBeInTheDocument()
  })

  it('sin retiro para esa comuna, ofrece quitar el producto para recibir el resto', () => {
    show([line(1, 'Cemento 25 kg'), line(2, 'Martillo')], { shippingAvailable: false, pickupOnlyProductIds: [1] })

    expect(screen.getByRole('alert')).toHaveTextContent(
      'Cemento 25 kg solo se retira en tienda, y no hay retiro disponible para Santiago. Quítalo del carrito para recibir el resto, o vuelve atrás y elige otra comuna.',
    )
  })

  it('sin cobertura, dice que no hay envío', () => {
    show([line(2, 'Martillo')], { shippingAvailable: false })

    expect(screen.getByRole('alert')).toHaveTextContent('No hay envío disponible para la dirección seleccionada.')
  })

  // V47.
  describe('el día de entrega', () => {
    it('ofrece los días de la forma marcada, y elegir uno lo guarda', async () => {
      const user = userEvent.setup()
      show([line(2, 'Martillo')], { shippingOptions: [despacho, retiro], shippingMethodId: 1 })

      const select = screen.getByLabelText('Día de entrega')
      expect(within(select).getAllByRole('option').map((option) => option.textContent)).toEqual([
        'Elige un día',
        'Sábado, 13 de febrero',
        'Lunes, 15 de febrero',
      ])
      // Con la lista de días, el plazo en días hábiles sobra.
      expect(screen.queryByText('Entrega: 2-4 días hábiles')).not.toBeInTheDocument()

      await user.selectOptions(select, '2027-02-15')

      expect(useCartStore.getState().deliveryDate).toBe('2027-02-15')
    })

    it('un retiro marcado que no pide el día no muestra la lista', () => {
      show([line(2, 'Martillo')], { shippingOptions: [despacho, retiro], shippingMethodId: 2 })

      expect(screen.queryByLabelText(/Día de/)).not.toBeInTheDocument()
    })

    it('un retiro que lo pide dice «Día de retiro», también si es la única forma', () => {
      show([line(1, 'Cemento 25 kg')], {
        shippingOptions: [{ ...retiro, deliveryDates: ['2027-02-13'] }],
        shippingMethodId: 2,
        pickupOnlyProductIds: [1],
      })

      expect(screen.getByLabelText('Día de retiro')).toBeInTheDocument()
    })

    it('el aviso de que falta va unido a la lista', () => {
      show([line(2, 'Martillo')], { shippingOptions: [despacho], shippingMethodId: 1 }, 'Elige el día en que quieres recibir tu pedido.')

      const select = screen.getByLabelText('Día de entrega')
      expect(select).toHaveAttribute('aria-invalid', 'true')
      expect(select).toHaveAccessibleDescription('Elige el día en que quieres recibir tu pedido.')
    })

    it('sin días que elegir, lo dice', () => {
      show([line(2, 'Martillo')], { shippingOptions: [{ ...despacho, deliveryDates: [] }], shippingMethodId: 1 })

      expect(screen.getByRole('alert')).toHaveTextContent(
        '«Despacho» no tiene días disponibles por ahora. Elige otra forma de recibir tu pedido.',
      )
      expect(screen.queryByLabelText('Día de entrega')).not.toBeInTheDocument()
    })
  })
})
