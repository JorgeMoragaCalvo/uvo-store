import { useEffect, useState } from 'react'
import { NavLink, Outlet, useLocation, useMatches, useNavigate } from 'react-router-dom'
import {
  Award,
  Banknote,
  BarChart3,
  CreditCard,
  CalendarClock,
  Image,
  LayoutDashboard,
  ListFilter,
  LogOut,
  Mail,
  Map,
  Menu,
  Package,
  Receipt,
  SendHorizontal,
  Settings,
  Shield,
  SlidersHorizontal,
  Tags,
  Ticket,
  Truck,
  UserCog,
  Users,
} from 'lucide-react'
import type { LucideIcon } from 'lucide-react'
import { Toaster } from '@/components/ui/sonner'
import { Button } from '@/components/ui/button'
import { Sheet, SheetContent, SheetTitle, SheetTrigger } from '@/components/ui/sheet'
import { hasPermission, useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import { adminApi } from '@/admin/services/adminApi'
import BillingNotice from '@/admin/components/BillingNotice'
import { BILLING_BLOCKED_EVENT, isPanelSuspended, useAdminBillingStore } from '@/admin/stores/useAdminBillingStore'
import { cn } from '@/lib/utils'
import { useDocumentTitle } from '@/hooks/useDocumentTitle'

// A1: `permission` is what reveals each entry. Dashboard has none — it's where every admin lands,
// whatever their role. Hiding a link is cosmetic; the endpoints behind it are enforced server-side.
const NAV_ITEMS: { to: string; label: string; icon: LucideIcon; end?: boolean; permission?: string; billing?: boolean }[] = [
  { to: '/admin', label: 'Dashboard', icon: LayoutDashboard, end: true },
  { to: '/admin/products', permission: 'products.view', label: 'Productos', icon: Package },
  { to: '/admin/categories', permission: 'categories.view', label: 'Categorías', icon: Tags },
  { to: '/admin/attributes', permission: 'products.view', label: 'Atributos', icon: SlidersHorizontal },
  { to: '/admin/brands', permission: 'products.view', label: 'Marcas', icon: Award },
  { to: '/admin/filters', permission: 'products.view', label: 'Filtros', icon: ListFilter },
  { to: '/admin/orders', permission: 'orders.view', label: 'Órdenes', icon: Receipt },
  { to: '/admin/outbox', permission: 'orders.view', label: 'Envíos fallidos', icon: SendHorizontal },
  { to: '/admin/customers', permission: 'customers.view', label: 'Clientes', icon: Users },
  { to: '/admin/coupons', permission: 'coupons.view', label: 'Cupones', icon: Ticket },
  { to: '/admin/users', permission: 'users.view', label: 'Usuarios', icon: UserCog },
  { to: '/admin/roles', permission: 'roles.view', label: 'Roles', icon: Shield },
  { to: '/admin/shipping/zones', permission: 'shipping.view', label: 'Zonas de envío', icon: Map },
  { to: '/admin/shipping/methods', permission: 'shipping.view', label: 'Métodos de envío', icon: Truck },
  { to: '/admin/shipping/rates', permission: 'shipping.view', label: 'Tarifas de envío', icon: Banknote },
  { to: '/admin/reports', permission: 'reports.view', label: 'Reportes', icon: BarChart3 },
  { to: '/admin/payment-gateways', permission: 'payments.view', label: 'Pasarelas de pago', icon: CreditCard },
  { to: '/admin/banners', permission: 'banners.view', label: 'Banners', icon: Image },
  { to: '/admin/settings/store', permission: 'settings.view', label: 'Config. de tienda', icon: Settings },
  { to: '/admin/settings/general', permission: 'settings.view', label: 'Config. general', icon: Settings },
  { to: '/admin/settings/mail', permission: 'settings.view', label: 'Correo', icon: Mail },
  // F3. Solo en una tienda cuya suscripción gestiona UvoPOS; sin permiso, la ve cualquier administrador.
  { to: '/admin/suscripcion', label: 'Suscripción', icon: CalendarClock, billing: true },
]

// PROD-24b. El título de la pestaña dice en qué sección se está: la entrada del menú cuyo destino es el
// prefijo más largo de la URL («/admin/products/3/edit» → Productos).
function sectionTitle(pathname: string) {
  const match = NAV_ITEMS.filter((item) => (item.end ? pathname === item.to : pathname.startsWith(item.to)))
    .sort((a, b) => b.to.length - a.to.length)[0]
  return match?.label ?? null
}

// F3. Con la tienda SUSPENDIDA o en BAJA el backend solo deja leer pedidos (y reembolsar) y ver la suscripción; el resto
// del panel respondería 403 en cada pantalla, así que se reemplaza por la de suscripción.
function isAllowedWhileSuspended(pathname: string) {
  return pathname === '/admin/suscripcion' || pathname === '/admin/orders' || pathname.startsWith('/admin/orders/')
}

function NavLinks({ onNavigate }: { onNavigate?: () => void }) {
  const user = useAdminAuthStore((state) => state.user)
  const billing = useAdminBillingStore((state) => state.billing)
  const suspended = isPanelSuspended(billing)
  const visible = NAV_ITEMS.filter(
    (item) =>
      (!item.permission || hasPermission(user, item.permission)) &&
      (!item.billing || billing?.managed) &&
      // F3. Suspendida o de baja, el menú se reduce a lo que el backend deja usar.
      (!suspended || isAllowedWhileSuspended(item.to)),
  )

  return (
    <nav aria-label="Menú del panel" className="flex flex-col gap-1 px-3">
      {visible.map((item) => (
        <NavLink
          key={item.to}
          to={item.to}
          end={item.end}
          onClick={onNavigate}
          className={({ isActive }) =>
            cn(
              'flex items-center gap-3 rounded-md px-3 py-2 text-sm font-medium transition-colors',
              // sidebar-primary y no secondary: en este proyecto secondary es un color de la marca, y con el texto oscuro
              // encima quedaba en 3,13:1 (el mínimo es 4,5:1).
              isActive
                ? 'bg-sidebar-primary text-sidebar-primary-foreground'
                : 'text-muted-foreground hover:bg-muted hover:text-foreground',
            )
          }
        >
          <item.icon aria-hidden="true" className="size-4" />
          {item.label}
        </NavLink>
      ))}
    </nav>
  )
}

export default function AdminLayout() {
  const user = useAdminAuthStore((state) => state.user)
  const logout = useAdminAuthStore((state) => state.logout)
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const [menuOpen, setMenuOpen] = useState(false)
  useDocumentTitle(sectionTitle(pathname), 'Panel de administración')

  // Hiding the menu entry isn't enough — the URL can be typed. Each admin route declares what it
  // needs via `handle` in router.tsx, so one check here covers all 36 of them without a wrapper
  // component per route (and without fighting the lazy loading from A6).
  const matches = useMatches() as { handle?: { permission?: string } }[]
  const required = matches.map((m) => m.handle?.permission).filter(Boolean) as string[]
  const allowed = required.every((permission) => hasPermission(user, permission))

  // F3. El estado de la suscripción: al entrar, al volver a la pestaña y cuando una petición choca con un bloqueo.
  const billing = useAdminBillingStore((state) => state.billing)
  const refreshBilling = useAdminBillingStore((state) => state.refresh)
  useEffect(() => {
    void refreshBilling()
    const onBlocked = () => void refreshBilling()
    const onVisible = () => {
      if (document.visibilityState === 'visible') void refreshBilling()
    }
    window.addEventListener(BILLING_BLOCKED_EVENT, onBlocked)
    document.addEventListener('visibilitychange', onVisible)
    return () => {
      window.removeEventListener(BILLING_BLOCKED_EVENT, onBlocked)
      document.removeEventListener('visibilitychange', onVisible)
    }
  }, [refreshBilling])
  const blockedBySubscription = isPanelSuspended(billing) && !isAllowedWhileSuspended(pathname)

  // GAP-13. Primero el servidor invalida el token y después se borra aquí. Se espera la respuesta a
  // propósito: si el logout llegara después de un login nuevo del mismo admin, revocaría ese token recién
  // emitido. Si falla o se agota el tope, se sale igual; el token vence solo (8 h).
  async function handleLogout() {
    try {
      await adminApi.auth.logout()
    } catch {
      // Sin red o sin respuesta: la sesión local se cierra de todos modos.
    }
    logout()
    useAdminBillingStore.getState().reset()
    navigate('/admin/login', { replace: true })
  }

  return (
    <div className="flex min-h-svh bg-muted/30">
      {/* PROD-24b. Sin esto, cada pantalla empieza recorriendo con Tab las 16 entradas del menú. */}
      <a
        href="#admin-main"
        className="sr-only focus:not-sr-only focus:fixed focus:left-4 focus:top-4 focus:z-[200] focus:rounded-md focus:bg-background focus:px-4 focus:py-2 focus:text-sm focus:font-medium focus:shadow-lg"
      >
        Saltar al contenido
      </a>
      <aside className="hidden w-64 shrink-0 border-r bg-background md:flex md:flex-col">
        <div className="flex h-14 items-center border-b px-4 text-lg font-semibold">UvoStore Admin</div>
        <div className="flex-1 py-4">
          <NavLinks />
        </div>
      </aside>

      <div className="flex min-w-0 flex-1 flex-col">
        <header className="flex h-14 items-center gap-3 border-b bg-background px-4">
          {/* PROD-24b. Controlado para cerrarlo al elegir una sección: antes quedaba abierto encima de la
              página nueva. El SheetTitle le da nombre al diálogo. */}
          <Sheet open={menuOpen} onOpenChange={setMenuOpen}>
            <SheetTrigger asChild>
              <Button variant="ghost" size="icon" className="md:hidden" aria-label="Abrir menú">
                <Menu className="size-5" />
              </Button>
            </SheetTrigger>
            <SheetContent side="left" className="w-64 gap-0 p-0" aria-describedby={undefined}>
              <SheetTitle className="flex h-14 shrink-0 items-center border-b px-4 text-lg font-semibold">
                UvoStore Admin
              </SheetTitle>
              {/* Las secciones no caben en la pantalla de un teléfono: sin desplazamiento, las últimas (Config. de tienda,
                  Config. general) quedaban fuera y no había cómo llegar. */}
              <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain py-4">
                <NavLinks onNavigate={() => setMenuOpen(false)} />
              </div>
            </SheetContent>
          </Sheet>

          <div className="ml-auto flex items-center gap-3">
            <span className="text-sm text-muted-foreground">{user?.name}</span>
            <Button variant="outline" size="sm" onClick={handleLogout}>
              <LogOut className="size-4" />
              Salir
            </Button>
          </div>
        </header>

        <BillingNotice billing={billing} />

        {/* pb-28: en un teléfono los avisos salen abajo, a todo el ancho, y tapaban el «Guardar» del final. Con este
            espacio, la página se puede subir hasta dejarlo a la vista. */}
        <main id="admin-main" tabIndex={-1} className="flex-1 p-4 pb-28 outline-none md:p-6">
          {blockedBySubscription ? (
            <div className="rounded-lg border border-dashed p-8 text-center">
              <p className="font-medium">Esta sección no está disponible mientras la tienda esté suspendida</p>
              <p className="mt-1 text-sm text-muted-foreground">
                Puedes revisar los pedidos y la{' '}
                <NavLink to="/admin/suscripcion" className="underline underline-offset-2">
                  suscripción
                </NavLink>
                .
              </p>
            </div>
          ) : allowed ? (
            <Outlet />
          ) : (
            <div className="rounded-lg border border-dashed p-8 text-center">
              <p className="font-medium">No tienes permiso para ver esta sección</p>
              <p className="mt-1 text-sm text-muted-foreground">
                Pídele a un administrador que revise tu rol.
              </p>
            </div>
          )}
        </main>
      </div>

      <Toaster />
    </div>
  )
}
