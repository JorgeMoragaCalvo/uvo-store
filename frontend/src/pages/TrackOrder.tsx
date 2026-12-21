import { useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import api from '../services/api'
import { friendlyError } from '../services/errors'
import type { ApiFailure } from '../services/errors'
import { formatCurrency } from '../utils/currency'
import { formatDeliveryDate } from '../utils/deliveryDate'
import { useStoreTitle } from '../hooks/useDocumentTitle'
import type { OrderTracking } from '../types/api'
import { CREDIT_NOTE_TYPE, documentTypeLabel } from '../utils/posDocument'

const STATUS_LABELS: Record<string, string> = {
  pending: 'Pendiente',
  processing: 'En preparación',
  shipped: 'Enviado',
  delivered: 'Entregado',
  cancelled: 'Cancelado',
}

const PAYMENT_STATUS_LABELS: Record<string, string> = {
  pending: 'Pendiente',
  paid: 'Pagado',
  failed: 'Fallido',
  refunded: 'Reembolsado',
}

export default function TrackOrder() {
  const [searchParams] = useSearchParams()
  const [orderNumber, setOrderNumber] = useState(searchParams.get('order') ?? '')
  const [result, setResult] = useState<OrderTracking | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)
  useStoreTitle('Rastrear pedido')

  async function handleSubmit(event: React.FormEvent) {
    event.preventDefault()
    if (!orderNumber.trim()) return

    setLoading(true)
    setError(null)
    setResult(null)

    try {
      const data = await api.orders.track(orderNumber.trim())
      setResult(data)
    } catch (error) {
      // PROD-24b. Una red caída no es «no existe ese pedido».
      setError(
        (error as ApiFailure).status === 404
          ? 'No encontramos un pedido con ese número. Verifica e intenta nuevamente.'
          : friendlyError(error, 'No pudimos buscar tu pedido. Inténtalo de nuevo en unos minutos.'),
      )
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="mx-auto max-w-lg p-4 py-10">
      <h1 className="mb-2 text-2xl font-semibold text-dark">Rastrear Pedido</h1>
      <p className="mb-6 text-sm text-secondary">Ingresa tu número de pedido para ver su estado.</p>

      <label htmlFor="track-order-number" className="mb-1 block text-sm font-medium text-dark">
        Número de pedido
      </label>
      <form onSubmit={handleSubmit} className="mb-6 flex gap-2">
        <input
          id="track-order-number"
          aria-describedby={error ? 'track-order-error' : undefined}
          value={orderNumber}
          onChange={(event) => setOrderNumber(event.target.value)}
          placeholder="ej: ORD-AAXFD5GP"
          className="min-w-0 flex-1 rounded border border-gray-400 px-3 py-2 text-base sm:text-sm"
        />
        <button
          type="submit"
          disabled={loading}
          className="rounded bg-primary px-4 py-2 text-sm font-medium text-white disabled:opacity-40"
        >
          {loading ? 'Buscando...' : 'Buscar'}
        </button>
      </form>

      {error && (
        <p id="track-order-error" role="alert" className="rounded bg-red-50 p-3 text-sm text-red-700">
          {error}
        </p>
      )}

      {result && (
        <div className="rounded-lg border border-gray-400 p-5">
          <div className="mb-4 flex items-center justify-between">
            <span className="font-semibold text-dark">{result.orderNumber}</span>
            {/* GAP-19. Texto oscuro: el primario sobre su propio tinte al 10 % no llega a 4,5:1 ni con un primario que
                sí lo cumple sobre blanco. */}
            <span className="rounded-full bg-primary/10 px-3 py-1 text-xs font-medium text-dark">
              {STATUS_LABELS[result.status] ?? result.status}
            </span>
          </div>

          <div className="space-y-2 text-sm text-secondary">
            <div className="flex justify-between">
              <span>Pago</span>
              <span>{PAYMENT_STATUS_LABELS[result.paymentStatus] ?? result.paymentStatus}</span>
            </div>
            <div className="flex justify-between">
              <span>Total</span>
              <span className="font-medium text-dark">{formatCurrency(result.total)}</span>
            </div>
            <div className="flex justify-between">
              <span>Artículos</span>
              <span>{result.itemsCount}</span>
            </div>
            <div className="flex justify-between">
              <span>Fecha</span>
              <span>{new Date(result.createdAt).toLocaleDateString('es-CL')}</span>
            </div>
            {result.shippingMethod && (
              <div className="flex justify-between gap-3">
                <span>Entrega</span>
                <span className="min-w-0 break-words text-right">{result.shippingMethod}</span>
              </div>
            )}
            {result.deliveryDate && (
              <div className="flex justify-between gap-3">
                <span>{result.pickup ? 'Día de retiro' : 'Día de entrega'}</span>
                <span className="text-right font-medium text-dark">{formatDeliveryDate(result.deliveryDate, true)}</span>
              </div>
            )}
            {result.pickup && result.pickupInstructions && (
              <p className="whitespace-pre-line break-words rounded bg-gray-50 p-3 text-dark">{result.pickupInstructions}</p>
            )}
            {result.trackingNumber && (
              <div className="flex justify-between">
                <span>N° de seguimiento</span>
                <span>{result.trackingNumber}</span>
              </div>
            )}
            {result.trackingUrl && (
              <a href={result.trackingUrl} target="_blank" rel="noreferrer" className="block text-primary underline">
                Ver seguimiento del courier
              </a>
            )}
            {/* S12. La boleta que emitió el POS. Pendiente mientras la empresa no la emite (o resuelve un error). */}
            {result.documents?.map((doc, i) => (
              <div key={i} className="flex justify-between">
                <span>{doc.status === 'PENDIENTE' ? 'Boleta' : documentTypeLabel(doc.type)}</span>
                <span>
                  {doc.status === 'PENDIENTE'
                    ? 'En emisión'
                    : doc.folio == null
                      ? 'Anulada'
                      : `N° ${doc.folio}${doc.status === 'ANULADO' ? ' (anulada)' : ''}`}
                </span>
              </div>
            ))}
            {/* Contrato v2 §9. Las notas de crédito de las devoluciones, debajo de la boleta. */}
            {result.documents?.flatMap((doc, i) =>
              (doc.creditNotes ?? []).map((note, j) => (
                <div key={`${i}-${j}`} className="flex justify-between">
                  <span>{documentTypeLabel(CREDIT_NOTE_TYPE)}</span>
                  <span>
                    {formatCurrency(note.total)} · {note.folio == null ? 'En emisión' : `N° ${note.folio}`}
                  </span>
                </div>
              )),
            )}
          </div>
        </div>
      )}
    </div>
  )
}
