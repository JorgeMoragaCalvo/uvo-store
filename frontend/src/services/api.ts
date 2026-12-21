import axios from 'axios'
import { STORE_UNAVAILABLE_CODE, STORE_UNAVAILABLE_EVENT } from './storeAvailability'
import type {
  Attribute,
  CartCalculationResult,
  CartItemInput,
  CartValidationResult,
  Category,
  CheckoutConfig,
  CheckoutRequestPayload,
  CheckoutSessionResult,
  GeoRegion,
  HomeBanner,
  MercadoPagoPreferenceResult,
  OrderConfirmation,
  OrderTracking,
  Page,
  PaymentVerificationResult,
  Product,
  ProductFacets,
  ProductFilterParams,
  ProductSearchParams,
  PublicShippingMethod,
  PublicStoreSettings,
  ShippingCoverage,
  WebpayCreateResult,
} from '../types/api'

// Resolved at RUNTIME from the page's own origin, not baked into the build — this SPA is one
// shared bundle serving every tenant (subdomain or custom domain), and the backend resolves the
// store from that same Host (see TenantResolutionFilter). In dev, Vite's own proxy (vite.config.ts)
// forwards /api/* to VITE_DEV_PROXY_TARGET so this still resolves to a real backend without a
// same-origin production reverse proxy.
const client = axios.create({
  baseURL: `${window.location.origin}/api/v1`,
  headers: {
    'Content-Type': 'application/json',
    Accept: 'application/json',
  },
  // Etapa 3 por rubro. Una lista va repetida (`brand=nike&brand=adidas`), que es lo que lee el servidor. Por omisión axios
  // manda `brand[]=`.
  paramsSerializer: { indexes: null },
})

client.interceptors.response.use(
  (response) => response.data,
  (error) => {
    const data = error.response?.data
    // F3. La tienda está suspendida o de baja por su suscripción: el backend responde 503 `STORE_UNAVAILABLE` a toda la
    // vitrina. Se avisa a RootLayout con un evento (no un import: este módulo lo importan los stores que el layout usa).
    if (error.response?.status === 503 && data && typeof data === 'object' && data.code === STORE_UNAVAILABLE_CODE) {
      window.dispatchEvent(new Event(STORE_UNAVAILABLE_EVENT))
    }
    // `status` aparte del cuerpo: una respuesta que no es del backend (un 502 del proxy, en HTML) no lo
    // trae, y sin él friendlyError la confundiría con una falla de red.
    return Promise.reject({
      message: data?.message ?? error.message,
      status: error.response?.status,
      ...(typeof data === 'object' ? data : {}),
    })
  },
)

export const api = {
  products: {
    getAll: (params?: ProductSearchParams): Promise<Page<Product>> => client.get('/products', { params }),
    // Cuántos productos hay en cada opción de los filtros.
    getFacets: (params?: ProductFilterParams): Promise<ProductFacets> => client.get('/products/facets', { params }),
    getFeatured: (): Promise<Product[]> => client.get('/products/featured'),
    getBySlug: (slug: string): Promise<Product> => client.get(`/products/${slug}`),
    getRelated: (slug: string): Promise<Product[]> => client.get(`/products/${slug}/related`),
  },
  categories: {
    getAll: (): Promise<Category[]> => client.get('/categories'),
    getBySlug: (slug: string): Promise<Category> => client.get(`/categories/${slug}`),
  },
  attributes: {
    getAll: (): Promise<Attribute[]> => client.get('/attributes'),
  },
  cart: {
    validate: (items: CartItemInput[]): Promise<CartValidationResult> => client.post('/cart/validate', { items }),
    calculate: (
      items: CartItemInput[],
      region?: string,
      commune?: string,
      couponCode?: string,
      shippingMethodId?: number,
    ): Promise<CartCalculationResult> =>
      client.post('/cart/calculate', { items, region, commune, couponCode, shippingMethodId }),
  },
  shipping: {
    // A7: the regions/communes the store actually delivers to, in the catalogue's canonical names.
    coverage: (): Promise<ShippingCoverage[]> => client.get('/shipping/coverage'),
    // GAP-18: para la política de envíos, en vez de métodos y plazos escritos a mano.
    methods: (): Promise<PublicShippingMethod[]> => client.get('/shipping/methods'),
  },
  geo: {
    // Lo usa el formulario de zonas del panel: las zonas se arman eligiendo de esta lista.
    regions: (): Promise<GeoRegion[]> => client.get('/geo/regions'),
  },
  checkout: {
    getConfig: (): Promise<CheckoutConfig> => client.get('/checkout/config'),
    createOrder: (payload: CheckoutRequestPayload): Promise<OrderConfirmation> => client.post('/checkout', payload),
  },
  // PROD-04: ninguno de los tres manda URLs de retorno. Las construye el backend desde la tienda de la
  // orden, que es quien sabe cuál es su dominio público — y aceptarlas del cliente era dejar que quien
  // llamara eligiera dónde acaba el pagador después de pagar.
  payment: {
    createCheckoutSession: (orderId: number): Promise<CheckoutSessionResult> =>
      client.post('/create-checkout-session', { orderId }),
    verify: (sessionId: string): Promise<PaymentVerificationResult> => client.post('/verify-payment', { sessionId }),
  },
  webpay: {
    create: (orderId: number): Promise<WebpayCreateResult> => client.post('/webpay/create', { orderId }),
  },
  mercadopago: {
    createPreference: (orderId: number): Promise<MercadoPagoPreferenceResult> =>
      client.post('/mercadopago/create-preference', { orderId }),
  },
  storeSettings: {
    get: (): Promise<PublicStoreSettings> => client.get('/store-settings'),
  },
  homeBanners: {
    getAll: (): Promise<HomeBanner[]> => client.get('/home-banners'),
  },
  orders: {
    track: (orderNumber: string): Promise<OrderTracking> => client.get('/orders/track', { params: { order_number: orderNumber } }),
  },
}

export default api
