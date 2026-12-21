import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import TrackOrder from './TrackOrder'
import api from '../services/api'
import type { OrderTracking, OrderTrackingDocument } from '../types/api'

vi.mock('../services/api', () => ({ default: { orders: { track: vi.fn() } } }))

function tracking(documents: OrderTrackingDocument[]): OrderTracking {
  return {
    orderNumber: 'UVO-1',
    status: 'processing',
    paymentStatus: 'paid',
    fulfillmentStatus: 'unfulfilled',
    trackingNumber: null,
    trackingUrl: null,
    total: 23970,
    itemsCount: 1,
    createdAt: '2026-12-15T15:00:00Z',
    shippedAt: null,
    deliveredAt: null,
    documents,
  }
}

async function search(documents: OrderTrackingDocument[]) {
  vi.mocked(api.orders.track).mockResolvedValue(tracking(documents))
  render(
    <MemoryRouter>
      <TrackOrder />
    </MemoryRouter>,
  )
  await userEvent.type(screen.getByLabelText('Número de pedido'), 'UVO-1')
  await userEvent.click(screen.getByRole('button', { name: 'Buscar' }))
  await screen.findByText('UVO-1')
}

// S12. La boleta que emitió el POS por la compra.
describe('TrackOrder: boleta', () => {
  beforeEach(() => vi.clearAllMocks())

  it('muestra el tipo y el folio de una boleta emitida', async () => {
    await search([{ type: 39, folio: 128734, status: 'EMITIDO', issuedAt: '2026-12-15T15:00:39Z' }])

    expect(screen.getByText('Boleta electrónica')).toBeInTheDocument()
    expect(screen.getByText('N° 128734')).toBeInTheDocument()
  })

  it('una boleta pendiente se ve como en emisión', async () => {
    await search([{ type: null, folio: null, status: 'PENDIENTE', issuedAt: null }])

    expect(screen.getByText('En emisión')).toBeInTheDocument()
  })

  it('una anulada lo dice', async () => {
    await search([{ type: 999, folio: 42, status: 'ANULADO', issuedAt: '2026-12-15T15:00:39Z' }])

    expect(screen.getByText('Comprobante de venta')).toBeInTheDocument()
    expect(screen.getByText('N° 42 (anulada)')).toBeInTheDocument()
  })

  // Contrato v2 §9: las notas de crédito de las devoluciones, debajo de la boleta.
  it('muestra las notas de crédito con su monto', async () => {
    await search([
      {
        type: 39, folio: 128734, status: 'EMITIDO', issuedAt: '2026-12-15T15:00:39Z',
        creditNotes: [
          { folio: 5531, status: 'EMITIDO', total: 10000, issuedAt: '2026-12-16T13:00:00Z' },
          { folio: null, status: 'PENDIENTE', total: 3000, issuedAt: null },
        ],
      },
    ])

    expect(screen.getAllByText('Nota de crédito electrónica')).toHaveLength(2)
    expect(screen.getByText(/\$10\.000 · N° 5531/)).toBeInTheDocument()
    expect(screen.getByText(/\$3\.000 · En emisión/)).toBeInTheDocument()
  })
})
