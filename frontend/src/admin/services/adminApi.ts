import axios from 'axios'
import type { BankTransfer, Page } from '@/types/api'
import type { BusinessType } from '@/utils/businessTypes'
import { useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import { handleAdminApiError } from '@/admin/services/handleAdminApiError'
import { UploadTooLargeError, uploadSizeError } from '@/admin/services/uploadLimits'
import type {
  Attribute,
  AttributeRequest,
  AttributeValueRequest,
  BrandDto,
  BrandRequest,
  BusinessTypeDto,
  SpecFilterDto,
  SpecFiltersRequest,
  VariationRequest,
  BankTransferUpdate,
  TransferInstitutionGroup,
  AdminCustomerDetailDto,
  AdminCustomerStatsDto,
  AdminCustomerSummaryDto,
  AdminLoginResponse,
  AdminOrderDetail,
  RefundResolution,
  RefundGoods,
  AdminOrderStats,
  AdminOrderSummary,
  AdminProductStats,
  AdminUserDto,
  CategoryDto,
  CategoryRevenueDto,
  CouponDto,
  CouponRequest,
  DeletionResultDto,
  DeliveryClosedDate,
  GeneralSettingsDto,
  GeneralSettingsUpdateRequest,
  HomeBannerDto,
  PaymentGateway,
  OutboxFailure,
  PaymentGatewayAvailability,
  PaymentGatewayConfigDto,
  PaymentMethodDetailDto,
  PaymentMethodRevenueDto,
  PaymentMethodsSummaryDto,
  PaymentStatusDistributionDto,
  PermissionDto,
  PosCapabilities,
  PosCategoryLink,
  PosOwnershipDto,
  PosStockReason,
  PosVariantCommandCapabilities,
  ProductSyncStatus,
  PosResyncSummary,
  PosConnectionKeyView,
  PosKeyDirection,
  PosVariantLink,
  ProductDto,
  ProductPricingDto,
  ProductReportRowDto,
  ProductsSummaryDto,
  RoleDto,
  RoleRequest,
  SalesByDayDto,
  SalesSummaryDto,
  ShippingAddressDto,
  ShippingMethodDto,
  ShippingMethodRequest,
  ShippingRateDto,
  ShippingRateRequest,
  ShippingZoneDto,
  ShippingZoneRequest,
  StoreSettingsDto,
  TopProductDto,
  StoreBilling,
  StoreMail,
  StoreMailTestResult,
  StoreMailUpdate,
} from '@/admin/types/admin'

const client = axios.create({
  baseURL: `${window.location.origin}/api/admin`,
  headers: { Accept: 'application/json' },
})

client.interceptors.request.use((config) => {
  const token = useAdminAuthStore.getState().token
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

// Aquí y no en cada pantalla: vale para todo lo que sube imágenes (productos, categorías, banners, tienda y usuarios).
client.interceptors.request.use((config) => {
  const problem = config.data instanceof FormData ? uploadSizeError(config.data) : null
  if (problem) throw new UploadTooLargeError(problem)
  return config
})

// F19: la decisión vive en handleAdminApiError, que es una función exportada para poder probarla —
// aquí dentro, como lambda, no había forma de llegar a ella desde un test.
client.interceptors.response.use((response) => response.data, handleAdminApiError)

export interface ProductListParams {
  search?: string
  type?: string
  categoryId?: number
  active?: boolean
  // V40. Sin el parámetro, los vigentes; con true, solo los descontinuados.
  discontinued?: boolean
  featured?: boolean
  stockStatus?: string
  priceRange?: string
  sortField?: string
  sortDirection?: 'asc' | 'desc'
  perPage?: number
  page?: number
}

export interface ReportDateRangeParams {
  startDate?: string
  endDate?: string
}

export interface ProductsReportListParams extends ReportDateRangeParams {
  categoryId?: number
  search?: string
  sortBy?: string
  sortDirection?: 'asc' | 'desc'
  page?: number
}

export interface ShippingRateListParams {
  methodId?: number
  zoneId?: number
}

export interface UserListParams {
  search?: string
  roleId?: number
  active?: boolean
  sortField?: string
  sortDirection?: 'asc' | 'desc'
  page?: number
}

export interface CustomerListParams {
  search?: string
  sortField?: string
  sortDirection?: 'asc' | 'desc'
  page?: number
}

export interface CouponListParams {
  search?: string
  status?: string
  page?: number
}

export interface OrderListParams {
  tab?: string
  search?: string
  paymentStatus?: string
  // V47. AAAA-MM-DD: las órdenes para entregar o retirar ese día.
  deliveryDate?: string
  sortField?: string
  sortDirection?: 'asc' | 'desc'
  page?: number
}

export const adminApi = {
  auth: {
    login: (email: string, password: string): Promise<AdminLoginResponse> =>
      client.post('/auth/login', { email, password }),
    forgotPassword: (email: string): Promise<void> => client.post('/auth/forgot-password', { email }),
    resetPassword: (token: string, password: string): Promise<void> =>
      client.post('/auth/reset-password', { token, password }),
    // PROD-06. Devuelve la sesión ya iniciada, con permisos, igual que el login: el invitado acaba de
    // demostrar que controla el buzón y acaba de fijar él mismo la contraseña.
    acceptInvitation: (token: string, password: string): Promise<AdminLoginResponse> =>
      client.post('/auth/accept-invitation', { token, password }),
    // GAP-13. Revoca el token en el servidor (todas las sesiones de este admin). Con tope corto: «Salir» lo
    // espera antes de seguir, y un backend que no contesta no puede dejar a nadie sin poder salir.
    logout: (): Promise<void> => client.post('/auth/logout', null, { timeout: 3000 }),
  },
  products: {
    list: (params: ProductListParams): Promise<Page<ProductDto>> => client.get('/products', { params }),
    stats: (): Promise<AdminProductStats> => client.get('/products/stats'),
    getById: (id: number): Promise<ProductDto> => client.get(`/products/${id}`),
    // POS-2. Qué campos de este producto gestiona UvoPOS; el formulario los bloquea y no los envía.
    posOwnership: (id: number): Promise<PosOwnershipDto> => client.get(`/products/${id}/pos-ownership`),
    // F4 (S3). Resolver un cambio en conflicto con UvoPOS: por campo, `mine` (tu cambio) o `theirs` (el del POS).
    resolvePosCommand: (id: number, commandId: number, choices: Record<string, 'mine' | 'theirs'>): Promise<PosOwnershipDto> =>
      client.post(`/products/${id}/pos-commands/${commandId}/resolve`, { choices }),
    // F4 (S3). Descartar un cambio rechazado o en conflicto: se queda lo del POS.
    discardPosCommand: (id: number, commandId: number): Promise<PosOwnershipDto> =>
      client.post(`/products/${id}/pos-commands/${commandId}/discard`),
    // F4. La insignia de la lista: vínculo con UvoPOS y el último cambio abierto o rechazado.
    posSyncStatus: (ids: number[]): Promise<ProductSyncStatus[]> =>
      client.get('/products/pos-sync-status', { params: { ids: ids.join(',') } }),
    // F4. Qué puede mandar al POS esta persona en esta tienda.
    posCapabilities: (): Promise<PosCapabilities> => client.get('/products/pos-capabilities'),
    // F4 (S6). Un movimiento con motivo en el POS, nunca un saldo.
    adjustPosStock: (id: number, delta: number, reason: PosStockReason, note: string): Promise<PosOwnershipDto> =>
      client.post(`/products/${id}/pos-stock-adjustments`, { delta, reason, note: note || null }),
    // F4 (S4). Crear en UvoPOS un producto que solo está en la tienda.
    publishToPos: (id: number): Promise<PosOwnershipDto> => client.post(`/products/${id}/pos-publish`),
    // Los precios guardados, sin la oferta aplicada, para editar el precio normal y la oferta.
    pricing: (id: number): Promise<ProductPricingDto> => client.get(`/products/${id}/pricing`),
    create: (formData: FormData): Promise<ProductDto> =>
      client.post('/products', formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
    update: (id: number, formData: FormData): Promise<ProductDto> =>
      client.put(`/products/${id}`, formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
    // V40. Con ventas o vínculo con el POS no se borra: se descontinúa, y la respuesta dice cuál de las dos.
    delete: (id: number): Promise<DeletionResultDto> => client.delete(`/products/${id}`),
    // Vuelve inactivo: el comerciante lo revisa y lo activa él.
    restore: (id: number): Promise<ProductDto> => client.post(`/products/${id}/restore`),
    // Per-image, unlike categories.removeImage — products have a gallery. Returns the refreshed
    // product so the caller sees which image was promoted to featured.
    removeImage: (id: number, imageId: number): Promise<ProductDto> =>
      client.delete(`/products/${id}/images/${imageId}`),
    toggleActive: (id: number): Promise<ProductDto> => client.post(`/products/${id}/toggle-active`),
    toggleFeatured: (id: number): Promise<ProductDto> => client.post(`/products/${id}/toggle-featured`),
    // Etapa 2 por rubro. Los nombres de características que la tienda ya usó, para sugerirlos al escribir.
    specNames: (): Promise<string[]> => client.get('/products/spec-names'),
    // Etapa 4 por rubro. Los que sugiere la plantilla del rubro de la tienda; vacío con «Otro».
    specSuggestions: (): Promise<string[]> => client.get('/products/spec-suggestions'),
    // Etapa 1 por rubro. Las variantes de un producto con variantes; crear y editar devuelven el producto entero.
    variations: {
      create: (productId: number, request: VariationRequest): Promise<ProductDto> =>
        client.post(`/products/${productId}/variations`, request),
      update: (productId: number, variationId: number, request: VariationRequest): Promise<ProductDto> =>
        client.put(`/products/${productId}/variations/${variationId}`, request),
      delete: (productId: number, variationId: number): Promise<void> =>
        client.delete(`/products/${productId}/variations/${variationId}`),
    },
  },
  // Etapa 1 por rubro. Los atributos de la tienda (Talla, Color) y sus valores; las escrituras devuelven el atributo.
  attributes: {
    list: (): Promise<Attribute[]> => client.get('/attributes'),
    create: (request: AttributeRequest): Promise<Attribute> => client.post('/attributes', request),
    update: (id: number, request: AttributeRequest): Promise<Attribute> => client.put(`/attributes/${id}`, request),
    delete: (id: number): Promise<void> => client.delete(`/attributes/${id}`),
    createValue: (attributeId: number, request: AttributeValueRequest): Promise<Attribute> =>
      client.post(`/attributes/${attributeId}/values`, request),
    updateValue: (valueId: number, request: AttributeValueRequest): Promise<Attribute> =>
      client.put(`/attributes/values/${valueId}`, request),
    deleteValue: (valueId: number): Promise<Attribute> => client.delete(`/attributes/values/${valueId}`),
  },
  // Etapa 2 por rubro. Las marcas de la tienda. Una en uso no se elimina: 400 con cuántos productos la usan.
  brands: {
    list: (): Promise<BrandDto[]> => client.get('/brands'),
    create: (request: BrandRequest): Promise<BrandDto> => client.post('/brands', request),
    update: (id: number, request: BrandRequest): Promise<BrandDto> => client.put(`/brands/${id}`, request),
    delete: (id: number): Promise<void> => client.delete(`/brands/${id}`),
  },
  // Etapa 3 por rubro. Qué características sirven de filtro en la tienda; guardar devuelve la lista como quedó.
  specFilters: {
    list: (): Promise<SpecFilterDto[]> => client.get('/spec-filters'),
    replace: (request: SpecFiltersRequest): Promise<SpecFilterDto[]> => client.put('/spec-filters', request),
  },
  // Etapa 4 por rubro. Las tres responden lo mismo: el rubro y lo que falta por agregar.
  businessType: {
    get: (): Promise<BusinessTypeDto> => client.get('/business-type'),
    update: (request: { businessType: BusinessType }): Promise<BusinessTypeDto> => client.put('/business-type', request),
    addSuggestions: (): Promise<BusinessTypeDto> => client.post('/business-type/suggestions'),
  },
  categories: {
    // V40. Sin argumento, las vigentes (también alimenta los selectores de categoría y de categoría padre, que
    // así no ofrecen las descontinuadas); con true, solo las descontinuadas.
    list: (discontinued = false): Promise<CategoryDto[]> =>
      client.get('/categories', { params: discontinued ? { discontinued: true } : undefined }),
    getById: (id: number): Promise<CategoryDto> => client.get(`/categories/${id}`),
    create: (formData: FormData): Promise<CategoryDto> =>
      client.post('/categories', formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
    update: (id: number, formData: FormData): Promise<CategoryDto> =>
      client.put(`/categories/${id}`, formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
    // V40. Vacía se borra; con solo hijos descontinuados se descontinúa; con algo vigente dentro, 400.
    delete: (id: number): Promise<DeletionResultDto> => client.delete(`/categories/${id}`),
    restore: (id: number): Promise<CategoryDto> => client.post(`/categories/${id}/restore`),
    removeImage: (id: number): Promise<CategoryDto> => client.delete(`/categories/${id}/image`),
    // V44. Borra la imagen y el texto de la guía propia.
    removeSizeGuide: (id: number): Promise<CategoryDto> => client.delete(`/categories/${id}/size-guide`),
    // F4 (S4). El vínculo con UvoPOS y crearla allí.
    posLink: (id: number): Promise<PosCategoryLink> => client.get(`/categories/${id}/pos-link`),
    publishToPos: (id: number): Promise<PosCategoryLink> => client.post(`/categories/${id}/pos-publish`),
  },
  reports: {
    sales: {
      summary: (params: ReportDateRangeParams & { paymentStatus?: string }): Promise<SalesSummaryDto> =>
        client.get('/reports/sales/summary', { params }),
      byDay: (params: ReportDateRangeParams): Promise<SalesByDayDto[]> => client.get('/reports/sales/by-day', { params }),
      topProducts: (params: ReportDateRangeParams): Promise<TopProductDto[]> => client.get('/reports/sales/top-products', { params }),
      byPaymentMethod: (params: ReportDateRangeParams): Promise<PaymentMethodRevenueDto[]> =>
        client.get('/reports/sales/by-payment-method', { params }),
    },
    products: {
      summary: (params: ReportDateRangeParams & { categoryId?: number; search?: string }): Promise<ProductsSummaryDto> =>
        client.get('/reports/products/summary', { params }),
      list: (params: ProductsReportListParams): Promise<Page<ProductReportRowDto>> => client.get('/reports/products', { params }),
      topByRevenue: (params: ReportDateRangeParams): Promise<ProductReportRowDto[]> =>
        client.get('/reports/products/top-by-revenue', { params }),
      topByQuantity: (params: ReportDateRangeParams): Promise<ProductReportRowDto[]> =>
        client.get('/reports/products/top-by-quantity', { params }),
      byCategory: (params: ReportDateRangeParams): Promise<CategoryRevenueDto[]> => client.get('/reports/products/by-category', { params }),
    },
    paymentMethods: {
      summary: (params: ReportDateRangeParams & { paymentStatus?: string }): Promise<PaymentMethodsSummaryDto> =>
        client.get('/reports/payment-methods/summary', { params }),
      list: (params: ReportDateRangeParams): Promise<PaymentMethodDetailDto[]> => client.get('/reports/payment-methods', { params }),
      statusDistribution: (params: ReportDateRangeParams): Promise<PaymentStatusDistributionDto[]> =>
        client.get('/reports/payment-methods/status-distribution', { params }),
    },
    exportCsv: (path: string, params: object): Promise<Blob> => client.get(path, { params, responseType: 'blob' }),
  },
  shippingZones: {
    list: (search?: string): Promise<ShippingZoneDto[]> => client.get('/shipping/zones', { params: { search } }),
    getById: (id: number): Promise<ShippingZoneDto> => client.get(`/shipping/zones/${id}`),
    create: (request: ShippingZoneRequest): Promise<ShippingZoneDto> => client.post('/shipping/zones', request),
    update: (id: number, request: ShippingZoneRequest): Promise<ShippingZoneDto> => client.put(`/shipping/zones/${id}`, request),
    delete: (id: number): Promise<void> => client.delete(`/shipping/zones/${id}`),
    toggleStatus: (id: number): Promise<ShippingZoneDto> => client.post(`/shipping/zones/${id}/toggle-status`),
  },
  shippingMethods: {
    list: (): Promise<ShippingMethodDto[]> => client.get('/shipping/methods'),
    getById: (id: number): Promise<ShippingMethodDto> => client.get(`/shipping/methods/${id}`),
    create: (request: ShippingMethodRequest): Promise<ShippingMethodDto> => client.post('/shipping/methods', request),
    update: (id: number, request: ShippingMethodRequest): Promise<ShippingMethodDto> =>
      client.put(`/shipping/methods/${id}`, request),
    delete: (id: number): Promise<void> => client.delete(`/shipping/methods/${id}`),
    toggleStatus: (id: number): Promise<ShippingMethodDto> => client.post(`/shipping/methods/${id}/toggle-status`),
    updateCredentials: (id: number, credentials: Record<string, string>): Promise<ShippingMethodDto> =>
      client.put(`/shipping/methods/${id}/credentials`, credentials),
  },
  // V47. Los días sin entregas ni retiros de la tienda: valen para todos sus métodos. La lista trae desde hoy.
  shippingClosedDates: {
    list: (): Promise<DeliveryClosedDate[]> => client.get('/shipping/closed-dates'),
    create: (date: string): Promise<DeliveryClosedDate> => client.post('/shipping/closed-dates', { date }),
    delete: (id: number): Promise<void> => client.delete(`/shipping/closed-dates/${id}`),
  },
  // PROD-12: los transportistas que esta instalación tiene habilitados. El formulario los pide en vez
  // de listar los dos literales que tenía escritos a mano, uno de los cuales no está implementado.
  shippingCarriers: {
    available: (): Promise<string[]> => client.get('/shipping/carriers'),
  },
  shippingRates: {
    list: (params: ShippingRateListParams): Promise<ShippingRateDto[]> => client.get('/shipping/rates', { params }),
    getById: (id: number): Promise<ShippingRateDto> => client.get(`/shipping/rates/${id}`),
    create: (request: ShippingRateRequest): Promise<ShippingRateDto> => client.post('/shipping/rates', request),
    update: (id: number, request: ShippingRateRequest): Promise<ShippingRateDto> => client.put(`/shipping/rates/${id}`, request),
    delete: (id: number): Promise<void> => client.delete(`/shipping/rates/${id}`),
    toggleStatus: (id: number): Promise<ShippingRateDto> => client.post(`/shipping/rates/${id}/toggle-status`),
  },
  users: {
    list: (params: UserListParams): Promise<Page<AdminUserDto>> => client.get('/users', { params }),
    getById: (id: number): Promise<AdminUserDto> => client.get(`/users/${id}`),
    create: (formData: FormData): Promise<AdminUserDto> =>
      client.post('/users', formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
    update: (id: number, formData: FormData): Promise<AdminUserDto> =>
      client.put(`/users/${id}`, formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
    delete: (id: number): Promise<void> => client.delete(`/users/${id}`),
    toggleStatus: (id: number): Promise<AdminUserDto> => client.post(`/users/${id}/toggle-status`),
    // PROD-06. Genera un token nuevo, así que el enlace del correo anterior deja de valer.
    resendInvitation: (id: number): Promise<AdminUserDto> => client.post(`/users/${id}/resend-invitation`),
  },
  roles: {
    list: (): Promise<RoleDto[]> => client.get('/roles'),
    getById: (id: number): Promise<RoleDto> => client.get(`/roles/${id}`),
    permissions: (): Promise<Record<string, PermissionDto[]>> => client.get('/roles/permissions'),
    create: (request: RoleRequest): Promise<RoleDto> => client.post('/roles', request),
    update: (id: number, request: RoleRequest): Promise<RoleDto> => client.put(`/roles/${id}`, request),
    delete: (id: number): Promise<void> => client.delete(`/roles/${id}`),
  },
  customers: {
    list: (params: CustomerListParams): Promise<Page<AdminCustomerSummaryDto>> => client.get('/customers', { params }),
    stats: (): Promise<AdminCustomerStatsDto> => client.get('/customers/stats'),
    getById: (id: number): Promise<AdminCustomerDetailDto> => client.get(`/customers/${id}`),
    getOrders: (id: number, page: number): Promise<Page<AdminOrderSummary>> =>
      client.get(`/customers/${id}/orders`, { params: { page } }),
    delete: (id: number): Promise<void> => client.delete(`/customers/${id}`),
    deleteAddress: (customerId: number, addressId: number): Promise<void> =>
      client.delete(`/customers/${customerId}/addresses/${addressId}`),
    setDefaultAddress: (customerId: number, addressId: number): Promise<ShippingAddressDto> =>
      client.post(`/customers/${customerId}/addresses/${addressId}/default`),
  },
  coupons: {
    list: (params: CouponListParams): Promise<Page<CouponDto>> => client.get('/coupons', { params }),
    getById: (id: number): Promise<CouponDto> => client.get(`/coupons/${id}`),
    create: (request: CouponRequest): Promise<CouponDto> => client.post('/coupons', request),
    update: (id: number, request: CouponRequest): Promise<CouponDto> => client.put(`/coupons/${id}`, request),
    delete: (id: number): Promise<void> => client.delete(`/coupons/${id}`),
    toggleStatus: (id: number): Promise<CouponDto> => client.post(`/coupons/${id}/toggle-status`),
  },
  orders: {
    list: (params: OrderListParams): Promise<Page<AdminOrderSummary>> => client.get('/orders', { params }),
    stats: (): Promise<AdminOrderStats> => client.get('/orders/stats'),
    getById: (id: number): Promise<AdminOrderDetail> => client.get(`/orders/${id}`),
    // S12: el PDF de la boleta que la tienda trajo del POS. Nunca una URL: lleva el RUT del comprador.
    getPosDocumentPdf: (orderId: number, documentId: number): Promise<Blob> =>
      client.get(`/orders/${orderId}/pos-documents/${documentId}/pdf`, { responseType: 'blob' }),
    // Contrato v2 §9: el PDF de una nota de crédito de la venta, por el número de su devolución.
    getCreditNotePdf: (orderId: number, documentId: number, reversalSeq: number): Promise<Blob> =>
      client.get(`/orders/${orderId}/pos-documents/${documentId}/credit-notes/${reversalSeq}/pdf`, {
        responseType: 'blob',
      }),
    markProcessing: (id: number): Promise<AdminOrderDetail> => client.post(`/orders/${id}/mark-processing`),
    markShipped: (id: number): Promise<AdminOrderDetail> => client.post(`/orders/${id}/mark-shipped`),
    markDelivered: (id: number): Promise<AdminOrderDetail> => client.post(`/orders/${id}/mark-delivered`),
    cancel: (id: number): Promise<AdminOrderDetail> => client.post(`/orders/${id}/cancel`),
    updateStatus: (id: number, status: string): Promise<AdminOrderDetail> =>
      client.put(`/orders/${id}/status`, { status }),
    updatePaymentStatus: (id: number, status: string): Promise<AdminOrderDetail> =>
      client.put(`/orders/${id}/payment-status`, { status }),
    saveTracking: (id: number, trackingNumber: string): Promise<AdminOrderDetail> =>
      client.post(`/orders/${id}/tracking`, { trackingNumber }),
    // G4. amount undefined = todo el saldo pendiente, que es el reembolso total. S7: con goods, el monto es lo que
    // suman esos productos y el envío, y la reversa va al POS.
    refund: (id: number, amount: number | undefined, reason: string, goods?: RefundGoods): Promise<AdminOrderDetail> =>
      client.post(`/orders/${id}/refund`, { amount, reason, ...goods }),
    // El dinero ya se devolvió desde el panel de la pasarela; esto solo lo registra.
    recordExternalRefund: (
      id: number,
      amount: number | undefined,
      reason: string,
      goods?: RefundGoods,
    ): Promise<AdminOrderDetail> => client.post(`/orders/${id}/refund/external`, { amount, reason, ...goods }),
    // GAP-02. Cierra un reembolso PENDING con lo que se vio en la pasarela. No mueve dinero.
    resolveRefund: (
      id: number,
      refundId: number,
      outcome: RefundResolution,
      reference: string,
      note: string,
    ): Promise<AdminOrderDetail> =>
      client.post(`/orders/${id}/refunds/${refundId}/resolve`, { outcome, reference, note }),
    // GAP-03. Vuelve a descontar las líneas que faltaron al pagar; si ya no falta ninguna, la orden se despacha.
    retryStock: (id: number): Promise<AdminOrderDetail> => client.post(`/orders/${id}/stock-shortage/retry`),
    // GAP-03. Desbloquea el despacho sin descontar nada; la nota es obligatoria y va al historial.
    releaseStockShortage: (id: number, note: string): Promise<AdminOrderDetail> =>
      client.post(`/orders/${id}/stock-shortage/release`, { note }),
  },
  // GAP-04. Las entregas del outbox que fallaron. Reintentar solo las devuelve a la cola: las entrega el despachador.
  outbox: {
    failed: (page: number): Promise<Page<OutboxFailure>> => client.get('/outbox/failed', { params: { page } }),
    retry: (id: number, note: string, posChecked: boolean): Promise<void> =>
      client.post(`/outbox/${id}/retry`, { note, posChecked }),
    resolve: (id: number, note: string): Promise<void> => client.post(`/outbox/${id}/resolve`, { note }),
  },
  paymentGateways: {
    list: (): Promise<PaymentGatewayConfigDto[]> => client.get('/payment-gateways'),
    availability: (): Promise<PaymentGatewayAvailability[]> => client.get('/payment-gateways/availability'),
    update: (gateway: PaymentGateway, enabled: boolean, credentials: Record<string, string>): Promise<PaymentGatewayConfigDto> =>
      client.put(`/payment-gateways/${gateway}`, { enabled, credentials }),
  },
  // IMP-07. El pago manual: transferencia bancaria con los datos de la tienda.
  bankTransfer: {
    get: (): Promise<BankTransfer> => client.get('/payment-methods/bank-transfer'),
    update: (body: BankTransferUpdate): Promise<BankTransfer> => client.put('/payment-methods/bank-transfer', body),
    institutions: (): Promise<TransferInstitutionGroup[]> => client.get('/payment-methods/bank-transfer/institutions'),
  },
  // F3. El derecho de uso según la suscripción en UvoPOS. Responde en cualquier estado.
  billing: {
    get: (): Promise<StoreBilling> => client.get('/billing'),
  },
  // V56. El correo de la tienda: su SMTP o un plan del servicio de la plataforma.
  mail: {
    get: (): Promise<StoreMail> => client.get('/mail'),
    update: (body: StoreMailUpdate): Promise<StoreMail> => client.put('/mail', body),
    test: (): Promise<StoreMailTestResult> => client.post('/mail/test'),
    contract: (planId: number): Promise<StoreMail> => client.post('/mail/subscription', { planId }),
    cancel: (): Promise<StoreMail> => client.delete('/mail/subscription'),
  },
  banners: {
    list: (search?: string): Promise<HomeBannerDto[]> => client.get('/home/banners', { params: { search } }),
    getById: (id: number): Promise<HomeBannerDto> => client.get(`/home/banners/${id}`),
    create: (formData: FormData): Promise<HomeBannerDto> =>
      client.post('/home/banners', formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
    update: (id: number, formData: FormData): Promise<HomeBannerDto> =>
      client.put(`/home/banners/${id}`, formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
    delete: (id: number): Promise<void> => client.delete(`/home/banners/${id}`),
    toggle: (id: number): Promise<HomeBannerDto> => client.post(`/home/banners/${id}/toggle`),
    reorder: (orderedIds: number[]): Promise<void> => client.post('/home/banners/reorder', { orderedIds }),
  },
  generalSettings: {
    get: (): Promise<GeneralSettingsDto> => client.get('/settings/general'),
    update: (settings: GeneralSettingsUpdateRequest): Promise<GeneralSettingsDto> => client.put('/settings/general', settings),
  },
  pos: {
    resync: (): Promise<PosResyncSummary> => client.post('/pos/resync'),
    // IMP-08. Las llaves de la conexión, sin secretos; revocar una es inmediato (contrato §2).
    keys: (): Promise<PosConnectionKeyView[]> => client.get('/pos/keys'),
    revokeKey: (direction: PosKeyDirection, keyId: string): Promise<PosConnectionKeyView[]> =>
      client.post('/pos/keys/revoke', { direction, keyId }),
    // IMP-08. El vínculo manual de cada variante con su Producto del POS.
    variantLinks: (productId: number): Promise<PosVariantLink[]> =>
      client.get(`/products/${productId}/variations/pos-links`),
    linkVariant: (productId: number, variationId: number, posProductId: number): Promise<PosVariantLink> =>
      client.put(`/products/${productId}/variations/${variationId}/pos-link`, { posProductId }),
    unlinkVariant: (productId: number, variationId: number): Promise<void> =>
      client.delete(`/products/${productId}/variations/${variationId}/pos-link`),
    // F4. Editar SKU y precio y ajustar el stock de una variante vinculada, por comando.
    variantCommands: (productId: number): Promise<PosVariantCommandCapabilities[]> =>
      client.get(`/products/${productId}/variations/pos-commands`),
    editVariant: (productId: number, variationId: number, sku: string, price: number): Promise<PosOwnershipDto> =>
      client.post(`/products/${productId}/variations/${variationId}/pos-edit`, { sku, price }),
    adjustVariantStock: (
      productId: number,
      variationId: number,
      delta: number,
      reason: PosStockReason,
      note: string,
    ): Promise<PosOwnershipDto> =>
      client.post(`/products/${productId}/variations/${variationId}/pos-stock-adjustments`, {
        delta,
        reason,
        note: note || null,
      }),
  },
  storeSettings: {
    get: (): Promise<StoreSettingsDto> => client.get('/settings/store'),
    update: (formData: FormData): Promise<StoreSettingsDto> =>
      client.put('/settings/store', formData, { headers: { 'Content-Type': 'multipart/form-data' } }),
  },
}

export default adminApi
