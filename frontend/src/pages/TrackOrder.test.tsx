import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import TrackOrder from './TrackOrder'
import api from '@/services/api'
import type { OrderTracking, OrderTrackingDocument } from '@/types/api'

vi.mock('@/services/api', () => ({ default: { orders: { track: vi.fn() } } }))

function tracking(overrides: Partial<OrderTracking> = {}): OrderTracking {
  return {
    orderNumber: 'ORD-1',
    status: 'pending',
    paymentStatus: 'pending',
    fulfillmentStatus: 'unfulfilled',
    trackingNumber: null,
    trackingUrl: null,
    total: 5000,
    itemsCount: 1,
    createdAt: '2026-12-01T12:00:00Z',
    shippedAt: null,
    deliveredAt: null,
    shippingMethod: null,
    pickup: false,
    pickupInstructions: null,
    deliveryDate: null,
    documents: [],
    ...overrides,
  }
}

async function search(order: OrderTracking) {
  vi.mocked(api.orders.track).mockResolvedValue(order)
  render(
    <MemoryRouter initialEntries={['/track-order?order=ORD-1']}>
      <TrackOrder />
    </MemoryRouter>,
  )
  await userEvent.setup().click(screen.getByRole('button', { name: 'Buscar' }))
  await screen.findByText('ORD-1')
}

// Etapa 5 por rubro. Quien eligió retiro no tenía dónde volver a ver la dirección ni el horario.
describe('TrackOrder: entrega', () => {
  it('con retiro dice dónde y cuándo', async () => {
    await search(tracking({ shippingMethod: 'Retiro en bodega', pickup: true, pickupInstructions: 'Av. Matta 1234' }))

    expect(screen.getByText('Retiro en bodega')).toBeInTheDocument()
    expect(screen.getByText('Av. Matta 1234')).toBeInTheDocument()
  })

  it('sin método de envío no muestra la línea', async () => {
    await search(tracking())

    expect(screen.queryByText('Entrega')).not.toBeInTheDocument()
    expect(screen.queryByText(/Día de/)).not.toBeInTheDocument()
  })

  // V47.
  it('dice el día de entrega elegido, con el año', async () => {
    await search(tracking({ shippingMethod: 'Despacho', deliveryDate: '2027-02-13' }))

    expect(screen.getByText('Día de entrega')).toBeInTheDocument()
    expect(screen.getByText('sábado, 13 de febrero de 2027')).toBeInTheDocument()
  })

  it('en un retiro dice el día de retiro', async () => {
    await search(tracking({ shippingMethod: 'Retiro en bodega', pickup: true, deliveryDate: '2027-02-13' }))

    expect(screen.getByText('Día de retiro')).toBeInTheDocument()
  })
})

function withDocuments(documents: OrderTrackingDocument[]): OrderTracking {
  return tracking({ documents })
}

// S12. La boleta que emitió el POS por la compra.
describe('TrackOrder: boleta', () => {
  beforeEach(() => vi.clearAllMocks())

  it('muestra el tipo y el folio de una boleta emitida', async () => {
    await search(withDocuments([{ type: 39, folio: 128734, status: 'EMITIDO', issuedAt: '2026-12-15T15:00:39Z' }]))

    expect(screen.getByText('Boleta electrónica')).toBeInTheDocument()
    expect(screen.getByText('N° 128734')).toBeInTheDocument()
  })

  it('una boleta pendiente se ve como en emisión', async () => {
    await search(withDocuments([{ type: null, folio: null, status: 'PENDIENTE', issuedAt: null }]))

    expect(screen.getByText('En emisión')).toBeInTheDocument()
  })

  it('una anulada lo dice', async () => {
    await search(withDocuments([{ type: 999, folio: 42, status: 'ANULADO', issuedAt: '2026-12-15T15:00:39Z' }]))

    expect(screen.getByText('Comprobante de venta')).toBeInTheDocument()
    expect(screen.getByText('N° 42 (anulada)')).toBeInTheDocument()
  })

  // Contrato v2 §9: las notas de crédito de las devoluciones, debajo de la boleta.
  it('muestra las notas de crédito con su monto', async () => {
    await search(withDocuments([
      {
        type: 39, folio: 128734, status: 'EMITIDO', issuedAt: '2026-12-15T15:00:39Z',
        creditNotes: [
          { folio: 5531, status: 'EMITIDO', total: 10000, issuedAt: '2026-12-16T13:00:00Z' },
          { folio: null, status: 'PENDIENTE', total: 3000, issuedAt: null },
        ],
      },
    ]))

    expect(screen.getAllByText('Nota de crédito electrónica')).toHaveLength(2)
    expect(screen.getByText(/\$10\.000 · N° 5531/)).toBeInTheDocument()
    expect(screen.getByText(/\$3\.000 · En emisión/)).toBeInTheDocument()
  })
})
