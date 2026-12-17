import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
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
}

function line(id: number, name: string, lineId = id, type: CartLine['type'] = 'product'): CartLine {
  return { id: lineId, type, product: { id, name } as Product, variation: null, quantity: 1 }
}

function show(items: CartLine[], totals: Partial<CartTotals>) {
  useCartStore.setState({
    ...useCartStore.getInitialState(),
    items,
    commune: 'Santiago',
    totals: { ...useCartStore.getInitialState().totals, shippingEnabled: true, shippingAvailable: true, ...totals },
  })
  return render(<DeliveryOptions />)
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
})
