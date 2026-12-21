import { useEffect, useRef, useState } from 'react'
import { Outlet } from 'react-router-dom'
import Header from '../components/layout/Header'
import Footer from '../components/layout/Footer'
import CartSidebar from '../components/cart/CartSidebar'
import Toast from '../components/Toast'
import { useFocusOnRouteChange } from '../hooks/useFocusOnRouteChange'
import { useStoreSettingsStore } from '../stores/useStoreSettingsStore'
import { STORE_UNAVAILABLE_EVENT } from '../services/storeAvailability'
import StoreUnavailable from '../pages/StoreUnavailable'

export default function RootLayout() {
  const fetchAll = useStoreSettingsStore((state) => state.fetchAll)
  const main = useRef<HTMLElement>(null)
  useFocusOnRouteChange(main)

  // F3. La suscripción de la tienda en UvoPOS la tiene suspendida o de baja: cualquier llamada de la vitrina responde
  // 503 `STORE_UNAVAILABLE`, y en vez de la tienda a medio cargar se muestra un aviso.
  const [unavailable, setUnavailable] = useState(false)
  useEffect(() => {
    const onUnavailable = () => setUnavailable(true)
    window.addEventListener(STORE_UNAVAILABLE_EVENT, onUnavailable)
    return () => window.removeEventListener(STORE_UNAVAILABLE_EVENT, onUnavailable)
  }, [])

  useEffect(() => {
    fetchAll()
  }, [fetchAll])

  if (unavailable) {
    return <StoreUnavailable />
  }

  return (
    <div className="flex min-h-svh flex-col">
      {/* PROD-24b. Para quien navega con teclado: sin esto, cada página empieza recorriendo el header entero. */}
      <a
        href="#main-content"
        className="sr-only focus:not-sr-only focus:fixed focus:left-4 focus:top-4 focus:z-[200] focus:rounded focus:bg-white focus:px-4 focus:py-2 focus:text-sm focus:font-medium focus:text-dark focus:shadow-lg"
      >
        Saltar al contenido
      </a>
      <Header />
      <main ref={main} id="main-content" tabIndex={-1} className="flex-1 outline-none">
        <Outlet />
      </main>
      <Footer />
      <CartSidebar />
      <Toast />
    </div>
  )
}
