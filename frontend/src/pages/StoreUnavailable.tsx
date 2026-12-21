import { useDocumentTitle } from '../hooks/useDocumentTitle'

/**
 * F3. Lo que ve el comprador cuando la tienda está suspendida o de baja por su suscripción (el backend responde 503
 * `STORE_UNAVAILABLE` con `Retry-After`). Sin datos de la tienda: no se pudieron cargar, y no hace falta explicar el
 * motivo al comprador.
 */
export default function StoreUnavailable() {
  useDocumentTitle(null, 'Tienda temporalmente no disponible')
  return (
    <main id="main-content" className="flex min-h-svh items-center justify-center bg-gray-50 px-4">
      <div className="max-w-md text-center">
        <h1 className="text-2xl font-semibold text-gray-900">Tienda temporalmente no disponible</h1>
        <p className="mt-3 text-gray-600">
          Esta tienda no está recibiendo pedidos en este momento. Vuelve a intentarlo más tarde.
        </p>
        <p className="mt-2 text-sm text-gray-500">
          Si ya compraste, tu pedido sigue registrado y la tienda lo atenderá.
        </p>
        <button
          type="button"
          onClick={() => window.location.reload()}
          className="mt-6 rounded-md border border-gray-300 bg-white px-4 py-2 text-sm font-medium text-gray-800 hover:bg-gray-100"
        >
          Reintentar
        </button>
      </div>
    </main>
  )
}
