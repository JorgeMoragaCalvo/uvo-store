import { beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Link, MemoryRouter, Route, Routes } from 'react-router-dom'
import { toast } from 'sonner'
import OrderDetail from './OrderDetail'
import adminApi from '@/admin/services/adminApi'
import { downloadBlob } from '@/admin/lib/downloadCsv'
import { useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import { useAdminOrdersStore } from '@/admin/stores/useAdminOrdersStore'
import type { AdminOrderDetail, AdminOrderItem, AdminOrderRefund } from '@/admin/types/admin'

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }))

vi.mock('@/admin/services/adminApi', () => ({
  default: {
    orders: {
      getById: vi.fn(),
      refund: vi.fn(),
      resolveRefund: vi.fn(),
      retryStock: vi.fn(),
      releaseStockShortage: vi.fn(),
      getPosDocumentPdf: vi.fn(),
      getCreditNotePdf: vi.fn(),
    },
  },
}))

vi.mock('@/admin/lib/downloadCsv', () => ({ downloadBlob: vi.fn(), downloadCsv: vi.fn() }))

function refund(overrides: Partial<AdminOrderRefund> = {}): AdminOrderRefund {
  return {
    id: 70,
    amount: 4000,
    type: 'PARTIAL',
    status: 'COMPLETED',
    gatewayReference: null,
    reason: null,
    userName: null,
    createdAt: '2026-11-01T00:00:00Z',
    ...overrides,
  }
}

function item(overrides: Partial<AdminOrderItem> = {}): AdminOrderItem {
  return {
    id: 1,
    productId: 5,
    productName: 'Polera',
    productSku: 'POL-1',
    variationId: null,
    quantity: 1,
    price: 10000,
    subtotal: 10000,
    stockMissing: false,
    refundableQuantity: 1,
    refundableAmount: 10000,
    ...overrides,
  }
}

function order(refunds: AdminOrderRefund[], overrides: Partial<AdminOrderDetail> = {}): AdminOrderDetail {
  return {
    id: 10,
    orderNumber: 'ORD-10',
    customerId: null,
    customerEmail: 'comprador@test.local',
    customerFirstName: 'Test',
    customerLastName: 'Comprador',
    customerPhone: null,
    status: 'PROCESSING',
    paymentStatus: 'PAID',
    fulfillmentStatus: 'UNFULFILLED',
    subtotal: 10000,
    discountAmount: 0,
    shippingCost: 0,
    taxAmount: 0,
    total: 10000,
    paymentMethod: 'WEBPAY',
    trackingNumber: null,
    trackingUrl: null,
    shippingAddress: null,
    billingAddress: null,
    shippingRegion: null,
    shippingCommune: null,
    shippingPostalCode: null,
    customerNotes: null,
    notes: null,
    items: [],
    createdAt: '2026-11-01T00:00:00Z',
    shippedAt: null,
    deliveredAt: null,
    refundedAmount: refunds.filter((r) => r.status !== 'FAILED').reduce((sum, r) => sum + r.amount, 0),
    refunds,
    stockShortage: false,
    taxIncluded: false,
    shippingMethod: 'Despacho a domicilio',
    pickup: false,
    deliveryDate: null,
    posDocuments: [],
    buyerTaxId: null,
    refundableShipping: 0,
    ...overrides,
  }
}

/**
 * GAP-02. Un reembolso con resultado incierto queda PENDING y reserva su importe. Sin el estado a la
 * vista no se distinguía de uno hecho, y la única forma de cerrarlo era SQL.
 */
describe('OrderDetail: estado y resolución de reembolsos', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    useAdminOrdersStore.setState({ detail: null, detailLoading: false })
    useAdminAuthStore.setState({
      token: 'jwt',
      user: { id: 1, name: 'Admin', email: 'admin@test.local', permissions: ['orders.view', 'orders.refund'] },
    })
  })

  async function renderOrder(detail: AdminOrderDetail) {
    vi.mocked(adminApi.orders.getById).mockResolvedValue(detail)
    render(
      <MemoryRouter initialEntries={['/admin/orders/10']}>
        <Routes>
          <Route path="/admin/orders/:id" element={<OrderDetail />} />
        </Routes>
      </MemoryRouter>,
    )
    await screen.findByText('Reembolsos')
  }

  // El código postal es opcional en el checkout: sin él, la dirección no deja una línea vacía.
  it('una dirección sin código postal no deja una línea vacía', async () => {
    const address = {
      firstName: 'Test', lastName: 'Comprador', company: null, addressLine1: 'Calle 1', addressLine2: null,
      city: 'Santiago', state: 'RM', postalCode: null, country: 'CL', phone: '+56911111111',
    }
    await renderOrder(order([], { shippingAddress: address }))

    const card = screen.getByText('Dirección de envío').closest('[data-slot="card"]')
    if (!card) throw new Error('no se encontró la tarjeta de la dirección')
    const lines = Array.from(card.querySelectorAll('p')).map((p) => p.textContent?.trim())
    expect(lines).not.toContain('')
    expect(screen.getByText('Calle 1')).toBeInTheDocument()
  })

  // S7: el reembolso por productos manda las líneas y el servidor calcula el monto; aquí se ve la misma cuenta.
  it('reembolsar eligiendo productos manda las líneas, el envío y si vuelven a bodega', async () => {
    const user = userEvent.setup()
    const detail = order([], {
      total: 38000,
      shippingCost: 3000,
      refundableShipping: 3000,
      items: [
        item({ id: 1, productName: 'Polera', quantity: 3, refundableQuantity: 3, refundableAmount: 30000 }),
        item({ id: 2, productName: 'Gorro', quantity: 1, refundableQuantity: 1, refundableAmount: 5000 }),
      ],
    })
    vi.mocked(adminApi.orders.refund).mockResolvedValue(detail)
    await renderOrder(detail)

    await user.click(screen.getByRole('button', { name: 'Elegir productos' }))
    await user.type(screen.getByLabelText(/Polera/), '2')
    await user.click(screen.getByLabelText(/Devolver el envío/))
    await user.click(screen.getByLabelText('La mercadería vuelve a bodega'))
    expect(screen.getByText('A devolver').nextSibling).toHaveTextContent('23.000')

    await user.click(screen.getByRole('button', { name: 'Reembolsar' }))
    expect(adminApi.orders.refund).toHaveBeenCalledWith(10, undefined, '', {
      lines: [{ orderItemId: 1, quantity: 2 }],
      returnShipping: true,
      restock: false,
    })
  })

  it('pedir más unidades de las que quedan no deja reembolsar', async () => {
    const user = userEvent.setup()
    await renderOrder(order([], { items: [item({ id: 1, quantity: 2, refundableQuantity: 1, refundableAmount: 10000 })] }))

    await user.click(screen.getByRole('button', { name: 'Elegir productos' }))
    await user.type(screen.getByLabelText(/Polera/), '2')
    expect(screen.getByRole('alert')).toHaveTextContent('sin pasar de las unidades que quedan')
    expect(screen.getByRole('button', { name: 'Reembolsar' })).toBeDisabled()
  })

  it('muestra el estado de cada reembolso y avisa lo que falta confirmar', async () => {
    await renderOrder(
      order([
        refund({ id: 1, status: 'COMPLETED', gatewayReference: 'NULLIFIED' }),
        refund({ id: 2, amount: 3000, status: 'PENDING' }),
        refund({ id: 3, amount: 2000, status: 'FAILED' }),
      ]),
    )

    expect(screen.getByText('Hecho')).toBeInTheDocument()
    expect(screen.getByText('Pendiente')).toBeInTheDocument()
    expect(screen.getByText('Rechazado')).toBeInTheDocument()
    expect(screen.getByText(/Incluye .*3\.000 sin confirmar/)).toBeInTheDocument()
    // Solo el pendiente se puede resolver.
    expect(screen.getAllByRole('button', { name: 'Sí se hizo' })).toHaveLength(1)
  })

  it('confirmar como hecho exige nota y referencia, y no mueve dinero: solo resuelve', async () => {
    const user = userEvent.setup()
    const pending = refund({ status: 'PENDING' })
    await renderOrder(order([pending]))
    vi.mocked(adminApi.orders.resolveRefund).mockResolvedValue(
      order([{ ...pending, status: 'COMPLETED', gatewayReference: 'REF-77' }]),
    )

    const done = screen.getByRole('button', { name: 'Sí se hizo' })
    const notDone = screen.getByRole('button', { name: 'No se hizo' })
    expect(done).toBeDisabled()
    expect(notDone).toBeDisabled()

    await user.type(screen.getByLabelText('Nota'), 'Visto en Transbank')
    // Con la nota basta para decir que no se hizo; para decir que sí, falta la referencia.
    expect(notDone).toBeEnabled()
    expect(done).toBeDisabled()

    await user.type(screen.getByLabelText('Referencia de la pasarela'), 'REF-77')
    await user.click(done)

    expect(adminApi.orders.resolveRefund).toHaveBeenCalledWith(10, 70, 'COMPLETED', 'REF-77', 'Visto en Transbank')
    expect(await screen.findByText('Hecho')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Sí se hizo' })).not.toBeInTheDocument()
  })

  it('marcar como no hecho manda FAILED', async () => {
    const user = userEvent.setup()
    const pending = refund({ status: 'PENDING' })
    await renderOrder(order([pending]))
    vi.mocked(adminApi.orders.resolveRefund).mockResolvedValue(order([{ ...pending, status: 'FAILED' }]))

    await user.type(screen.getByLabelText('Nota'), 'No aparece en Transbank')
    await user.click(screen.getByRole('button', { name: 'No se hizo' }))

    expect(adminApi.orders.resolveRefund).toHaveBeenCalledWith(10, 70, 'FAILED', '', 'No aparece en Transbank')
    expect(await screen.findByText('Rechazado')).toBeInTheDocument()
  })
})

/**
 * GAP-03. Una orden cobrada sin stock para alguna línea quedaba con una nota en un historial que el panel no
 * muestra, y se podía marcar enviada como cualquier otra.
 */
describe('OrderDetail: orden cobrada sin stock', () => {
  const shortOrder = () =>
    order([], {
      stockShortage: true,
      items: [
        item({ id: 1, productName: 'Polera', stockMissing: true }),
        item({ id: 2, productName: 'Gorro', stockMissing: false }),
      ],
    })

  beforeEach(() => {
    vi.clearAllMocks()
    useAdminOrdersStore.setState({ detail: null, detailLoading: false })
    useAdminAuthStore.setState({
      token: 'jwt',
      user: { id: 1, name: 'Admin', email: 'admin@test.local', permissions: ['orders.view', 'orders.manage'] },
    })
  })

  async function renderOrder(detail: AdminOrderDetail) {
    vi.mocked(adminApi.orders.getById).mockResolvedValue(detail)
    render(
      <MemoryRouter initialEntries={['/admin/orders/10']}>
        <Routes>
          <Route path="/admin/orders/:id" element={<OrderDetail />} />
        </Routes>
      </MemoryRouter>,
    )
    await screen.findByText('Productos')
  }

  it('avisa qué falta y no deja despachar', async () => {
    await renderOrder(shortOrder())

    expect(screen.getByText('Cobrada sin stock')).toBeInTheDocument()
    expect(screen.getByText(/no había stock para Polera \(×1\)\./)).toBeInTheDocument()
    // Una insignia en la cabecera y otra en la línea que falta; la otra línea no lleva.
    expect(screen.getAllByText('Sin stock')).toHaveLength(2)
    expect(screen.getByRole('button', { name: 'Marcar enviada' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Marcar entregada' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Guardar' })).toBeDisabled()
    // Preparar sí.
    expect(screen.getByRole('button', { name: 'Marcar en proceso' })).toBeEnabled()
  })

  it('una orden con stock no muestra nada de esto', async () => {
    await renderOrder(order([], { items: [item()] }))

    expect(screen.queryByText('Cobrada sin stock')).not.toBeInTheDocument()
    expect(screen.queryByText('Sin stock')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Marcar enviada' })).toBeEnabled()
  })

  it('reintentar el descuento con reposición desbloquea el despacho', async () => {
    const user = userEvent.setup()
    await renderOrder(shortOrder())
    vi.mocked(adminApi.orders.retryStock).mockResolvedValue(order([], { items: [item()] }))

    await user.click(screen.getByRole('button', { name: 'Reintentar descuento' }))

    expect(adminApi.orders.retryStock).toHaveBeenCalledWith(10)
    expect(toast.success).toHaveBeenCalledWith('Stock descontado: la orden ya se puede despachar')
    expect(screen.queryByText('Cobrada sin stock')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Marcar enviada' })).toBeEnabled()
  })

  it('si el reintento no alcanza, lo dice y la orden sigue bloqueada', async () => {
    const user = userEvent.setup()
    await renderOrder(shortOrder())
    vi.mocked(adminApi.orders.retryStock).mockResolvedValue(shortOrder())

    await user.click(screen.getByRole('button', { name: 'Reintentar descuento' }))

    expect(toast.success).toHaveBeenCalledWith('Todavía falta stock para algunas líneas')
    expect(screen.getByRole('button', { name: 'Marcar enviada' })).toBeDisabled()
  })

  it('liberar el bloqueo exige una nota', async () => {
    const user = userEvent.setup()
    await renderOrder(shortOrder())
    vi.mocked(adminApi.orders.releaseStockShortage).mockResolvedValue(order([], { items: [item()] }))

    const release = screen.getByRole('button', { name: 'Liberar bloqueo' })
    expect(release).toBeDisabled()

    await user.type(screen.getByLabelText('Nota'), 'Conseguido en la otra sucursal')
    await user.click(release)

    expect(adminApi.orders.releaseStockShortage).toHaveBeenCalledWith(10, 'Conseguido en la otra sucursal')
    expect(screen.queryByText('Cobrada sin stock')).not.toBeInTheDocument()
  })
})

/**
 * GAP-05. Con precios con IVA incluido el IVA está dentro del subtotal: listado como sumando, la columna
 * 11.900 − 1.000 + 1.740 no daba el total de 10.900.
 */
describe('OrderDetail: IVA de la orden', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    useAdminOrdersStore.setState({ detail: null, detailLoading: false })
    useAdminAuthStore.setState({
      token: 'jwt',
      user: { id: 1, name: 'Admin', email: 'admin@test.local', permissions: ['orders.view'] },
    })
  })

  async function renderOrder(detail: AdminOrderDetail) {
    vi.mocked(adminApi.orders.getById).mockResolvedValue(detail)
    render(
      <MemoryRouter initialEntries={['/admin/orders/10']}>
        <Routes>
          <Route path="/admin/orders/:id" element={<OrderDetail />} />
        </Routes>
      </MemoryRouter>,
    )
    await screen.findByText('Productos')
  }

  it('con IVA incluido lo muestra como nota y no como sumando', async () => {
    await renderOrder(
      order([], { taxIncluded: true, subtotal: 11900, discountAmount: 1000, taxAmount: 1740, total: 10900 }),
    )

    expect(screen.queryByText('Impuesto')).not.toBeInTheDocument()
    expect(screen.getByText(/IVA incluido: .*1\.740/)).toBeInTheDocument()
  })

  it('con IVA sumado lo lista como un sumando más', async () => {
    await renderOrder(
      order([], { taxIncluded: false, subtotal: 10000, discountAmount: 1000, taxAmount: 1710, total: 10710 }),
    )

    expect(screen.getByText('Impuesto')).toBeInTheDocument()
    expect(screen.queryByText(/IVA incluido/)).not.toBeInTheDocument()
  })

  // S12. El documento del POS: emitido con su folio, y un error con el motivo (solo en el panel).
  // Contrato v2 §9: las notas de crédito de las devoluciones, bajo la boleta, con el motivo de un error.
  it('muestra las notas de crédito de la boleta', async () => {
    await renderOrder(
      order([], {
        posDocuments: [
          {
            id: 5, companyId: 12, saleId: 90311, type: 39, expectedType: null, folio: 128734, status: 'EMITIDO',
            siiStatus: 'ACEPTADO', issuedAt: '2026-12-15T15:00:39Z', errorMessage: null, updatedAt: '2026-12-15T15:00:41Z',
            pdfAvailable: true,
            creditNotes: [
              {
                id: 1, reversalSeq: 1, folio: 5531, status: 'EMITIDO', total: 10000, siiStatus: 'ACEPTADO',
                issuedAt: '2026-12-16T13:00:00Z', errorMessage: null, pdfAvailable: true,
              },
              {
                id: 2, reversalSeq: 2, folio: null, status: 'ERROR', total: 3000, siiStatus: null, issuedAt: null,
                errorMessage: 'Sin folios', pdfAvailable: false,
              },
              {
                id: 3, reversalSeq: 3, folio: 5540, status: 'EMITIDO', total: 2000, siiStatus: null, issuedAt: null,
                errorMessage: null, pdfAvailable: false,
              },
            ],
          },
        ],
      }),
    )

    expect(screen.getByText('Notas de crédito')).toBeInTheDocument()
    expect(screen.getByText('Nota de crédito electrónica N° 5531')).toBeInTheDocument()
    expect(screen.getByText(/Devolución 1 · \$10\.000 · SII: ACEPTADO/)).toBeInTheDocument()
    expect(screen.getByText('Nota de crédito electrónica (por emitir)')).toBeInTheDocument()
    expect(screen.getByText('Sin folios')).toBeInTheDocument()

    // La boleta y la nota 1 tienen PDF; la nota 3, emitida, todavía no llega del POS.
    const buttons = screen.getAllByRole('button', { name: 'Descargar PDF' })
    expect(buttons).toHaveLength(2)
    expect(screen.getByText('El PDF todavía se está trayendo del POS.')).toBeInTheDocument()

    const blob = new Blob(['%PDF-'], { type: 'application/pdf' })
    vi.mocked(adminApi.orders.getCreditNotePdf).mockResolvedValue(blob)
    buttons[1].click()
    await vi.waitFor(() => expect(adminApi.orders.getCreditNotePdf).toHaveBeenCalledWith(expect.any(Number), 5, 1))
    await vi.waitFor(() => expect(downloadBlob).toHaveBeenCalledWith(blob, 'nota-credito-61-5531.pdf'))
  })

  it('muestra la boleta del POS con su folio', async () => {
    await renderOrder(
      order([], {
        posDocuments: [
          {
            id: 5, companyId: 12, saleId: 90311, type: 39, expectedType: null, folio: 128734, status: 'EMITIDO',
            siiStatus: 'ACEPTADO', issuedAt: '2026-12-15T15:00:39Z', errorMessage: null, updatedAt: '2026-12-15T15:00:41Z',
            pdfAvailable: false,
            creditNotes: [],
          },
        ],
      }),
    )

    expect(screen.getByText('Boleta electrónica N° 128734')).toBeInTheDocument()
    expect(screen.getByText('Emitido')).toBeInTheDocument()
    expect(screen.getByText('SII: ACEPTADO')).toBeInTheDocument()
    // Emitida, pero el PDF todavía no llega del POS: sin botón.
    expect(screen.getByText('El PDF todavía se está trayendo del POS.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Descargar PDF' })).not.toBeInTheDocument()
  })

  it('con el PDF traído, lo descarga del panel con su nombre', async () => {
    const blob = new Blob(['%PDF-1.4'], { type: 'application/pdf' })
    vi.mocked(adminApi.orders.getPosDocumentPdf).mockResolvedValue(blob)
    await renderOrder(
      order([], {
        posDocuments: [
          {
            id: 5, companyId: 12, saleId: 90311, type: 39, expectedType: null, folio: 128734, status: 'EMITIDO',
            siiStatus: 'ACEPTADO', issuedAt: '2026-12-15T15:00:39Z', errorMessage: null, updatedAt: '2026-12-15T15:00:41Z',
            pdfAvailable: true,
            creditNotes: [],
          },
        ],
      }),
    )

    await userEvent.click(screen.getByRole('button', { name: 'Descargar PDF' }))

    expect(adminApi.orders.getPosDocumentPdf).toHaveBeenCalledWith(10, 5)
    expect(downloadBlob).toHaveBeenCalledWith(blob, 'documento-39-128734.pdf')
  })

  it('un error de emisión muestra el motivo', async () => {
    await renderOrder(
      order([], {
        posDocuments: [
          {
            id: 6, companyId: 12, saleId: 90311, type: null, expectedType: 41, folio: null, status: 'ERROR',
            siiStatus: null, issuedAt: null, errorMessage: 'Sin folios CAF', updatedAt: '2026-12-15T15:00:41Z',
            pdfAvailable: false,
            creditNotes: [],
          },
        ],
      }),
    )

    expect(screen.getByText('Boleta exenta electrónica (por emitir)')).toBeInTheDocument()
    expect(screen.getByText('Error de emisión')).toBeInTheDocument()
    expect(screen.getByText('Sin folios CAF')).toBeInTheDocument()
  })

  it('sin documentos del POS no aparece la tarjeta', async () => {
    await renderOrder(order([]))

    expect(screen.queryByText('Boleta')).not.toBeInTheDocument()
  })
})

// Etapa 5 por rubro. El panel no decía cómo se entregaba el pedido, y un retiro se podía despachar por error.
describe('OrderDetail: entrega', () => {
  const address = {
    firstName: 'Ana',
    lastName: 'Rojas',
    addressLine1: 'Calle Uno 123',
    addressLine2: null,
    city: 'Santiago',
    state: 'Metropolitana de Santiago',
    postalCode: null,
    phone: '+56911111111',
  } as unknown as AdminOrderDetail['shippingAddress']

  async function renderOrder(detail: AdminOrderDetail) {
    useAdminOrdersStore.setState({ detail: null })
    vi.mocked(adminApi.orders.getById).mockResolvedValue(detail)
    render(
      <MemoryRouter initialEntries={['/admin/orders/10']}>
        <Routes>
          <Route path="/admin/orders/:id" element={<OrderDetail />} />
        </Routes>
      </MemoryRouter>,
    )
    await screen.findByText('Productos')
  }

  it('un despacho muestra el método y la dirección de envío', async () => {
    await renderOrder(order([], { shippingMethod: 'Despacho a domicilio', pickup: false, shippingAddress: address }))

    expect(screen.getByText('Entrega')).toBeInTheDocument()
    expect(screen.getByText('Despacho a domicilio')).toBeInTheDocument()
    expect(screen.getByText('Dirección de envío')).toBeInTheDocument()
    expect(screen.queryByText(/no lo despaches/i)).not.toBeInTheDocument()
  })

  it('un retiro avisa que no se despacha, y no llama «de envío» a la dirección', async () => {
    await renderOrder(order([], { shippingMethod: 'Bodega Matta', pickup: true, shippingAddress: address }))

    expect(screen.getByText('Bodega Matta')).toBeInTheDocument()
    expect(screen.getByText(/lo retira en la tienda: no lo despaches/i)).toBeInTheDocument()
    expect(screen.getByText('Dirección del comprador')).toBeInTheDocument()
    expect(screen.queryByText('Dirección de envío')).not.toBeInTheDocument()
  })

  // V47.
  it('muestra el día que eligió el comprador', async () => {
    await renderOrder(order([], { shippingMethod: 'Bodega Matta', pickup: true, deliveryDate: '2027-02-13' }))

    expect(screen.getByText('Día de retiro:')).toBeInTheDocument()
    expect(screen.getByText('sábado, 13 de febrero de 2027')).toBeInTheDocument()
  })

  it('sin día elegido no muestra la línea', async () => {
    await renderOrder(order([], { shippingAddress: address }))

    expect(screen.queryByText(/Día de (entrega|retiro)/)).not.toBeInTheDocument()
  })
})

/**
 * Abrir una orden, volver y abrir otra enseguida. La ficha muestra solo la orden de la dirección: con la anterior a la
 * vista, «Cancelar» o «Reembolsar» se aplicarían a la que no es.
 */
describe('OrderDetail: pasar de una orden a otra', () => {
  const other = order([], { id: 11, orderNumber: 'ORD-11' })

  beforeEach(() => {
    vi.clearAllMocks()
    useAdminOrdersStore.setState({ detail: null, detailLoading: false })
  })

  /** Abre la 10 y enseguida la 11. Las consultas quedan pendientes: cada prueba decide cuál se responde primero. */
  async function openTwo(beforeLeaving?: (requests: Pending[]) => Promise<void>) {
    const requests: Pending[] = []
    vi.mocked(adminApi.orders.getById).mockImplementation(
      () => new Promise((resolve, reject) => requests.push({ resolve, reject })),
    )
    render(
      <MemoryRouter initialEntries={['/admin/orders/10']}>
        <Link to="/admin/orders/11">Abrir la otra</Link>
        <Routes>
          <Route path="/admin/orders/:id" element={<OrderDetail />} />
        </Routes>
      </MemoryRouter>,
    )
    await beforeLeaving?.(requests)
    await userEvent.setup().click(screen.getByRole('link', { name: 'Abrir la otra' }))
    return requests
  }

  it('conserva la última aunque la anterior responda después', async () => {
    const requests = await openTwo()

    await act(async () => requests[1].resolve(other))
    expect(screen.getByRole('heading', { name: 'ORD-11' })).toBeInTheDocument()
    await act(async () => requests[0].resolve(order([])))

    expect(screen.getByRole('heading', { name: 'ORD-11' })).toBeInTheDocument()
  })

  it('no muestra la anterior mientras carga la última, ni si la última falla', async () => {
    const requests = await openTwo(async (pending) => {
      await act(async () => pending[0].resolve(order([])))
      expect(screen.getByRole('heading', { name: 'ORD-10' })).toBeInTheDocument()
    })
    expect(screen.queryByRole('heading', { name: 'ORD-10' })).not.toBeInTheDocument()

    await act(async () => requests[1].reject({ message: 'timeout' }))

    expect(toast.error).toHaveBeenCalledWith('No se pudo cargar la orden')
    expect(screen.queryByRole('heading', { name: 'ORD-10' })).not.toBeInTheDocument()
  })

  it('una acción de la anterior que termina tarde no la trae de vuelta', async () => {
    let finish!: (updated: AdminOrderDetail) => void
    const requests = await openTwo(async (pending) => {
      await act(async () => pending[0].resolve(order([])))
      void useAdminOrdersStore.getState().applyDetailUpdate(() => new Promise((resolve) => (finish = resolve)))
    })
    await act(async () => requests[1].resolve(other))

    await act(async () => finish(order([], { status: 'CANCELLED' })))

    expect(screen.getByRole('heading', { name: 'ORD-11' })).toBeInTheDocument()
  })
})

describe('OrderDetail: la orden no carga', () => {
  it('lo dice en la página, y deja reintentar o volver', async () => {
    vi.clearAllMocks()
    useAdminOrdersStore.setState({ detail: null, detailLoading: false })
    vi.mocked(adminApi.orders.getById).mockRejectedValue({ message: 'timeout' })
    const user = userEvent.setup()
    render(
      <MemoryRouter initialEntries={['/admin/orders/10']}>
        <Routes>
          <Route path="/admin/orders" element={<p>Lista de órdenes</p>} />
          <Route path="/admin/orders/:id" element={<OrderDetail />} />
        </Routes>
      </MemoryRouter>,
    )

    expect(await screen.findByText('No se pudo cargar la orden.')).toBeInTheDocument()
    expect(screen.queryByText('Cargando…')).not.toBeInTheDocument()

    vi.mocked(adminApi.orders.getById).mockResolvedValue(order([]))
    await user.click(screen.getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByRole('heading', { name: 'ORD-10' })).toBeInTheDocument()
    expect(screen.queryByText('No se pudo cargar la orden.')).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Volver a las órdenes' }))
    expect(screen.getByText('Lista de órdenes')).toBeInTheDocument()
  })

  it('desde el error también se puede volver a la lista', async () => {
    vi.clearAllMocks()
    useAdminOrdersStore.setState({ detail: null, detailLoading: false })
    vi.mocked(adminApi.orders.getById).mockRejectedValue({ message: 'timeout' })
    render(
      <MemoryRouter initialEntries={['/admin/orders/10']}>
        <Routes>
          <Route path="/admin/orders" element={<p>Lista de órdenes</p>} />
          <Route path="/admin/orders/:id" element={<OrderDetail />} />
        </Routes>
      </MemoryRouter>,
    )
    await screen.findByText('No se pudo cargar la orden.')

    await userEvent.setup().click(screen.getByRole('button', { name: 'Volver a las órdenes' }))

    expect(screen.getByText('Lista de órdenes')).toBeInTheDocument()
  })
})

interface Pending {
  resolve: (detail: AdminOrderDetail) => void
  reject: (error: unknown) => void
}
