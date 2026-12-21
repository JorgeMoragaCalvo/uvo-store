import { createBrowserRouter } from 'react-router-dom'
import type { RouteObject } from 'react-router-dom'
import RootLayout from './layouts/RootLayout'
import Home from './pages/Home'
import Shop from './pages/Shop'
import ProductDetail from './pages/ProductDetail'
import Cart from './pages/Cart'
import OrderSuccess from './pages/OrderSuccess'
import TrackOrder from './pages/TrackOrder'
import Terms from './pages/legal/Terms'
import Privacy from './pages/legal/Privacy'
import ShippingPolicy from './pages/legal/ShippingPolicy'
import ReturnsPolicy from './pages/legal/ReturnsPolicy'
import NotFound from './pages/NotFound'
import RouteError from './components/RouteError'
import { ContentLoading, PageLoading } from './components/RouteLoading'

// A6: the whole app used to be one 1.14 MB chunk — someone landing on the storefront downloaded the
// entire admin panel, recharts and the store-onboarding page before seeing a product.
//
// The split is by audience, not by route count. The storefront stays statically imported: it's the
// hot path, its pages are small, and making them lazy would add a network round trip in the middle
// of buying. Everything behind /admin and /plataforma is loaded on demand through React Router 7's
// own `lazy` (the idiomatic form with createBrowserRouter — the router handles the pending state,
// so no React.lazy or Suspense wrappers are needed).
const lazyRoute = (load: () => Promise<{ default: React.ComponentType }>) =>
  async () => ({ Component: (await load()).default })

// GAP-20. Al entrar directo a una ruta `lazy`, el router no termina de iniciarse hasta que baja su chunk, y
// mientras tanto pinta el `HydrateFallback` más profundo del match. Sin ninguno la página quedaba en blanco
// y React Router avisaba en la consola («No `HydrateFallback` element provided...»). Va estático en la ruta,
// no dentro de `lazy`: lo que devuelve `lazy` llega tarde para la carga inicial. Toda ruta `lazy` nueva de
// primer nivel necesita el suyo (components/RouteLoading.tsx).

// Exportadas aparte para poder montarlas en un router de memoria en las pruebas.
export const routes: RouteObject[] = [
  {
    path: '/',
    element: <RootLayout />,
    // Si falla el propio layout, no hay dónde pintar el error más que a página completa.
    errorElement: <RouteError />,
    children: [
      {
        // PROD-24b. Ruta sin path para que un error en una página se muestre DENTRO del layout, con el
        // header y el footer, y no reemplace la tienda entera.
        errorElement: <RouteError />,
        HydrateFallback: ContentLoading,
        children: [
          { index: true, element: <Home /> },
          { path: 'shop', element: <Shop /> },
          { path: 'category/:slug', element: <Shop /> },
          { path: 'product/:slug', element: <ProductDetail /> },
          { path: 'cart', element: <Cart /> },
          // The one storefront route loaded on demand: zod + react-hook-form live here and
          // nowhere else, and someone browsing the catalogue shouldn't pay for them. The chunk
          // arrives while the customer is still filling in the first step.
          { path: 'checkout', lazy: lazyRoute(() => import('./pages/Checkout')) },
          { path: 'order-success', element: <OrderSuccess /> },
          { path: 'track-order', element: <TrackOrder /> },
          { path: 'terminos-y-condiciones', element: <Terms /> },
          { path: 'politica-de-privacidad', element: <Privacy /> },
          { path: 'politica-de-envios', element: <ShippingPolicy /> },
          { path: 'politica-de-devoluciones', element: <ReturnsPolicy /> },
          { path: '*', element: <NotFound /> },
        ],
      },
    ],
  },
  { path: '/admin/login', errorElement: <RouteError home="/admin" />, HydrateFallback: PageLoading, lazy: lazyRoute(() => import('./admin/pages/Login')) },
  { path: '/admin/forgot-password', errorElement: <RouteError home="/admin" />, HydrateFallback: PageLoading, lazy: lazyRoute(() => import('./admin/pages/ForgotPassword')) },
  { path: '/admin/reset-password', errorElement: <RouteError home="/admin" />, HydrateFallback: PageLoading, lazy: lazyRoute(() => import('./admin/pages/ResetPassword')) },
  // PROD-06. Pública y fuera del AdminLayout, como las otras tres: quien llega aquí todavía no tiene
  // contraseña, así que no puede tener sesión. El correo de la invitación enlaza exactamente a esta ruta
  // (AdminInvitationMailer.body), que hasta ahora respondía 404.
  { path: '/admin/aceptar-invitacion', errorElement: <RouteError home="/admin" />, HydrateFallback: PageLoading, lazy: lazyRoute(() => import('./admin/pages/AcceptInvitation')) },
  { path: '/plataforma/nueva-tienda', errorElement: <RouteError />, HydrateFallback: PageLoading, lazy: lazyRoute(() => import('./platform/pages/NewStore')) },
  {
    path: '/admin',
    // The guarded shell itself is lazy too, so the storefront never pulls in AdminLayout, its nav,
    // or the auth store.
    lazy: async () => {
      const [{ default: RequireAdminAuth }, { default: AdminLayout }] = await Promise.all([
        import('./admin/components/RequireAdminAuth'),
        import('./admin/layouts/AdminLayout'),
      ])
      return {
        Component: () => (
          <RequireAdminAuth>
            <AdminLayout />
          </RequireAdminAuth>
        ),
      }
    },
    errorElement: <RouteError home="/admin" />,
    HydrateFallback: PageLoading,
    children: [
      {
        // Igual que en la tienda: el error de una sección queda dentro del panel, con su menú.
        errorElement: <RouteError home="/admin" />,
        children: [
          // A1: `handle.permission` is what AdminLayout checks before rendering the outlet, so typing a
          // URL is guarded the same as clicking the menu. Dashboard has none — every admin lands there.
          { index: true, lazy: lazyRoute(() => import('./admin/pages/Dashboard')) },
          { path: 'products', lazy: lazyRoute(() => import('./admin/pages/products/ProductsList')), handle: { permission: 'products.view' } },
          { path: 'products/new', lazy: lazyRoute(() => import('./admin/pages/products/ProductForm')), handle: { permission: 'products.manage' } },
          { path: 'products/:id/edit', lazy: lazyRoute(() => import('./admin/pages/products/ProductForm')), handle: { permission: 'products.manage' } },
          { path: 'categories', lazy: lazyRoute(() => import('./admin/pages/categories/CategoriesList')), handle: { permission: 'categories.view' } },
          // Etapa 1 por rubro. Los atributos (Talla, Color) son parte del catálogo de productos: mismos permisos.
          { path: 'attributes', lazy: lazyRoute(() => import('./admin/pages/attributes/AttributesPage')), handle: { permission: 'products.view' } },
          // Etapa 2 por rubro. Las marcas, igual.
          { path: 'brands', lazy: lazyRoute(() => import('./admin/pages/brands/BrandsPage')), handle: { permission: 'products.view' } },
          // Etapa 3 por rubro. Qué características filtran la tienda.
          { path: 'filters', lazy: lazyRoute(() => import('./admin/pages/filters/FiltersPage')), handle: { permission: 'products.view' } },
          { path: 'categories/new', lazy: lazyRoute(() => import('./admin/pages/categories/CategoryForm')), handle: { permission: 'categories.manage' } },
          { path: 'categories/:id/edit', lazy: lazyRoute(() => import('./admin/pages/categories/CategoryForm')), handle: { permission: 'categories.manage' } },
          { path: 'orders', lazy: lazyRoute(() => import('./admin/pages/orders/OrdersList')), handle: { permission: 'orders.view' } },
          { path: 'orders/:id', lazy: lazyRoute(() => import('./admin/pages/orders/OrderDetail')), handle: { permission: 'orders.view' } },
          { path: 'coupons', lazy: lazyRoute(() => import('./admin/pages/coupons/CouponsList')), handle: { permission: 'coupons.view' } },
          // GAP-04. Las entregas del outbox que fallaron. Ver con orders.view; reintentar o resolver pide orders.manage.
          { path: 'outbox', lazy: lazyRoute(() => import('./admin/pages/outbox/OutboxFailures')), handle: { permission: 'orders.view' } },
          { path: 'coupons/new', lazy: lazyRoute(() => import('./admin/pages/coupons/CouponForm')), handle: { permission: 'coupons.manage' } },
          { path: 'coupons/:id/edit', lazy: lazyRoute(() => import('./admin/pages/coupons/CouponForm')), handle: { permission: 'coupons.manage' } },
          { path: 'customers', lazy: lazyRoute(() => import('./admin/pages/customers/CustomersList')), handle: { permission: 'customers.view' } },
          { path: 'customers/:id', lazy: lazyRoute(() => import('./admin/pages/customers/CustomerDetail')), handle: { permission: 'customers.view' } },
          { path: 'users', lazy: lazyRoute(() => import('./admin/pages/users/UsersList')), handle: { permission: 'users.view' } },
          { path: 'users/new', lazy: lazyRoute(() => import('./admin/pages/users/UserForm')), handle: { permission: 'users.manage' } },
          { path: 'users/:id/edit', lazy: lazyRoute(() => import('./admin/pages/users/UserForm')), handle: { permission: 'users.manage' } },
          { path: 'roles', lazy: lazyRoute(() => import('./admin/pages/roles/RolesList')), handle: { permission: 'roles.view' } },
          { path: 'roles/new', lazy: lazyRoute(() => import('./admin/pages/roles/RoleForm')), handle: { permission: 'roles.manage' } },
          { path: 'roles/:id/edit', lazy: lazyRoute(() => import('./admin/pages/roles/RoleForm')), handle: { permission: 'roles.manage' } },
          { path: 'shipping/zones', lazy: lazyRoute(() => import('./admin/pages/shipping/ZonesList')), handle: { permission: 'shipping.view' } },
          { path: 'shipping/zones/new', lazy: lazyRoute(() => import('./admin/pages/shipping/ZoneForm')), handle: { permission: 'shipping.manage' } },
          { path: 'shipping/zones/:id/edit', lazy: lazyRoute(() => import('./admin/pages/shipping/ZoneForm')), handle: { permission: 'shipping.manage' } },
          { path: 'shipping/methods', lazy: lazyRoute(() => import('./admin/pages/shipping/MethodsList')), handle: { permission: 'shipping.view' } },
          { path: 'shipping/methods/new', lazy: lazyRoute(() => import('./admin/pages/shipping/MethodForm')), handle: { permission: 'shipping.manage' } },
          { path: 'shipping/methods/:id/edit', lazy: lazyRoute(() => import('./admin/pages/shipping/MethodForm')), handle: { permission: 'shipping.manage' } },
          { path: 'shipping/rates', lazy: lazyRoute(() => import('./admin/pages/shipping/RatesList')), handle: { permission: 'shipping.view' } },
          { path: 'shipping/rates/new', lazy: lazyRoute(() => import('./admin/pages/shipping/RateForm')), handle: { permission: 'shipping.manage' } },
          { path: 'shipping/rates/:id/edit', lazy: lazyRoute(() => import('./admin/pages/shipping/RateForm')), handle: { permission: 'shipping.manage' } },
          // The only route that pulls in recharts — with this split it lands in its own chunk.
          { path: 'reports', lazy: lazyRoute(() => import('./admin/pages/reports/Reports')), handle: { permission: 'reports.view' } },
          { path: 'payment-gateways', lazy: lazyRoute(() => import('./admin/pages/payment-gateways/PaymentGateways')), handle: { permission: 'payments.view' } },
          { path: 'banners', lazy: lazyRoute(() => import('./admin/pages/banners/BannersList')), handle: { permission: 'banners.view' } },
          { path: 'banners/new', lazy: lazyRoute(() => import('./admin/pages/banners/BannerForm')), handle: { permission: 'banners.manage' } },
          { path: 'banners/:id/edit', lazy: lazyRoute(() => import('./admin/pages/banners/BannerForm')), handle: { permission: 'banners.manage' } },
          { path: 'settings/general', lazy: lazyRoute(() => import('./admin/pages/settings/GeneralSettings')), handle: { permission: 'settings.view' } },
          { path: 'settings/store', lazy: lazyRoute(() => import('./admin/pages/settings/StoreSettingsPage')), handle: { permission: 'settings.view' } },
          { path: 'settings/mail', lazy: lazyRoute(() => import('./admin/pages/settings/MailSettings')), handle: { permission: 'settings.view' } },
          // F3. Sin permiso propio: es lo que tiene que poder leer cualquier administrador de una tienda suspendida.
          { path: 'suscripcion', lazy: lazyRoute(() => import('./admin/pages/billing/Subscription')) },
          { path: '*', lazy: lazyRoute(() => import('./admin/pages/AdminNotFound')) },
        ],
      },
    ],
  },
]

export const router = createBrowserRouter(routes)

export default router
