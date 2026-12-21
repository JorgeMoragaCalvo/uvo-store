import type { AttributeType, BankAccountType } from '@/types/api'
import type { BusinessType } from '@/utils/businessTypes'

export interface AdminLoginResponse {
  token: string
  id: number
  name: string
  email: string
  type: string
  // A1: the panel used to show every section to anyone holding a token, because it had no idea what
  // the signed-in user was allowed to do. These are the `domain.action` names of their role.
  permissions: string[]
}

export interface CategoryRef {
  id: number
  name: string
  slug: string
}

export interface CategoryDto {
  id: number
  name: string
  slug: string
  description: string | null
  image: string | null
  parentId: number | null
  active: boolean
  sortOrder: number
  parent: CategoryRef | null
  children: CategoryRef[]
  // V44. La guía de tallas propia. La heredada de la categoría padre no viene aquí.
  sizeGuideImage: string | null
  sizeGuideText: string | null
  // Productos asignados directamente: en el panel, todos menos los descontinuados; en la API pública, solo los activos.
  productsCount: number
}

// V40. Qué hizo «Eliminar»: borrar de verdad lo que nadie usa, o descontinuar lo que tiene historial (ventas o
// vínculo con el POS en un producto; solo hijos descontinuados en una categoría).
export type DeletionOutcome = 'DELETED' | 'DISCONTINUED'

export interface DeletionResultDto {
  outcome: DeletionOutcome
}

// M5: these three used to be declared here in full, duplicating Product/ProductImage/
// ProductVariation in @/types/api — same fields, contradictory nullability. One definition now,
// re-exported under the names the admin panel already imports, so no call site changes.
export type {
  Product as ProductDto,
  ProductImage as ProductImageDto,
  ProductVariation as ProductVariationDto,
  Attribute,
  AttributeValue,
  AttributeType,
} from '@/types/api'

// Etapa 1 por rubro. Mirrors AttributeRequest: sin slug, el backend lo genera del nombre (y al editar lo conserva).
export interface AttributeRequest {
  name: string
  type: AttributeType
}

// Etapa 2 por rubro. Una marca en la página «Marcas». productsCount cuenta todos sus productos, también los
// descontinuados: son los que impiden eliminarla.
export interface BrandDto {
  id: number
  name: string
  slug: string
  productsCount: number
}

// Mirrors BrandRequest: sin slug, el backend lo genera del nombre.
export interface BrandRequest {
  name: string
}

// Etapa 3 por rubro. Una característica en la página «Filtros». Las encendidas vienen primero, en su orden. valuesCount es 0
// si todos sus valores son textos largos, que no sirven de opción.
export interface SpecFilterDto {
  key: string
  name: string
  productsCount: number
  valuesCount: number
  enabled: boolean
}

// Mirrors SpecFiltersRequest: las claves que filtran, en orden. Reemplaza la lista completa.
export interface SpecFiltersRequest {
  filters: string[]
}

// Etapa 4 por rubro. Un atributo de la plantilla que falta, o al que le faltan valores (`existing`).
export interface MissingAttribute {
  name: string
  existing: boolean
  values: { value: string; colorHex: string | null }[]
}

export interface SuggestedBenefit {
  icon: string
  title: string
  description: string
}

// Mirrors BusinessTypeDto: el rubro y lo que falta de su plantilla. Los beneficios vienen siempre todos: los usa el
// formulario, y no se agregan solos.
export interface BusinessTypeDto {
  businessType: BusinessType
  attributes: MissingAttribute[]
  filters: string[]
  benefits: SuggestedBenefit[]
}

// Mirrors AttributeValueRequest. Sin sortOrder, un valor nuevo va al final y uno editado conserva su lugar.
export interface AttributeValueRequest {
  value: string
  colorHex?: string | null
  sortOrder?: number
}

// Mirrors VariationRequest (VariationCommand explica cada nulo). Al editar: sku, price y stock nulos se conservan
// (así se envían los de una variante vinculada a UvoPOS); compareAtPrice, weight e imageId se reemplazan; active
// nulo se conserva. attributeValueIdsByAttributeId vacío o nulo conserva los valores.
export interface VariationRequest {
  attributeValueIdsByAttributeId?: Record<number, number> | null
  price?: number | null
  stock?: number | null
  sku?: string | null
  compareAtPrice?: number | null
  weight?: number | null
  imageId?: number | null
  active?: boolean | null
}

export interface AdminProductStats {
  total: number
  active: number
  outOfStock: number
  lowStock: number
}

// POS-2. Los campos de un producto que puede gestionar UvoPOS, con los mismos nombres que el formulario
// envía al backend. Cuáles gestiona de verdad lo dicen los flags de su mapeo.
// F6: 'active' es la publicación en la tienda web, que en la v2 decide UvoPOS.
export type PosOwnedField = 'name' | 'description' | 'sku' | 'price' | 'stock' | 'manageStock' | 'active'

// F4 (S3). Un cambio de nombre, SKU o precio enviado a UvoPOS como comando. Los valores van con los nombres del
// contrato: `price` es un entero en pesos.
export type PosCommandValue = string | number | null

export interface PosCommandConflict {
  version: number
  // Los campos que el POS cambió a otro valor desde que se abrió el formulario.
  fields: Record<string, { base: PosCommandValue; mine: PosCommandValue; theirs: PosCommandValue }>
  // Los que no chocan: se mandan junto con lo que se elija.
  pending: Record<string, PosCommandValue>
}

export interface PosPendingCommand {
  id: number
  // F4: la edición (S3), el alta del producto en el POS (S4) o un ajuste de stock (S6).
  kind?:
    | 'PRODUCT_EDIT'
    | 'PRODUCT_CREATE'
    | 'STOCK_ADJUST'
    | 'CATEGORY_CREATE'
    | 'CATEGORY_EDIT'
    | 'PRODUCT_DISCONTINUE'
    | 'PRODUCT_REACTIVATE'
  status: 'PENDING' | 'CONFLICT' | 'REJECTED'
  changes: Record<string, PosCommandValue>
  conflict: PosCommandConflict | null
  error: string | null
  // El envío se rindió: se reintenta desde «Envíos fallidos».
  sendFailed: boolean
  createdAt: string
}

export interface PosOwnershipDto {
  lockedFields: PosOwnedField[]
  // F4 (S3). Los del POS que esta persona edita ahora: se envían a UvoPOS al guardar.
  commandFields?: PosOwnedField[]
  command?: PosPendingCommand | null
  // S4: no está en UvoPOS y esta persona puede crearlo ahí. S6: su stock se ajusta en el POS desde aquí.
  canPublish?: boolean
  canAdjustStock?: boolean
}

// F4. Qué se puede hacer desde la tienda con cada variante vinculada a UvoPOS.
export interface PosVariantCommandCapabilities {
  variationId: number
  canEdit: boolean
  canAdjustStock: boolean
}

// F4. La insignia de la lista de productos.
export interface ProductSyncStatus {
  productId: number
  linked: boolean
  commandKind: PosPendingCommand['kind'] | null
  commandStatus: 'PENDING' | 'CONFLICT' | 'REJECTED' | null
}

// F4. Qué puede mandar al POS esta persona en esta tienda.
export interface PosCapabilities {
  createProducts: boolean
  createCategories: boolean
  adjustStock: boolean
}

export type PosStockReason = 'MERMA' | 'RECUENTO' | 'DEVOLUCION' | 'OTRO'

// F4 (S4). El vínculo de una categoría con UvoPOS.
export interface PosCategoryLink {
  linked: boolean
  canPublish: boolean
  kind?: PosPendingCommand['kind'] | null
  status: 'PENDING' | 'REJECTED' | null
  error: string | null
}

// Ofertas desde el panel. Los precios guardados, sin la oferta aplicada: en ProductDto, `price` es el
// precio vigente, y cargarlo como precio normal guardaría el de oferta en su lugar.
export interface ProductPricingDto {
  regularPrice: number | null
  onSale: boolean
  salePrice: number | null
  discountPercentage: number | null
  saleStartsAt: string | null
  saleEndsAt: string | null
}

export interface AddressDto {
  firstName: string | null
  lastName: string | null
  company: string | null
  addressLine1: string | null
  addressLine2: string | null
  city: string | null
  state: string | null
  postalCode: string | null
  country: string | null
  phone: string | null
}

export interface SalesSummaryDto {
  totalOrders: number
  // F20: `totalRevenue` es el NETO (bruto menos reembolsos). Antes era el bruto, y un reembolso parcial
  // no lo bajaba porque la orden sigue PAID.
  totalRevenue: number
  grossRevenue: number
  refundedAmount: number
  totalItems: number
  averageOrderValue: number
  paidOrders: number
  pendingOrders: number
  failedOrders: number
}

export interface SalesByDayDto {
  date: string
  ordersCount: number
  revenue: number
  paidOrders: number
}

export interface TopProductDto {
  id: number
  name: string
  totalQuantity: number
  totalRevenue: number
  ordersCount: number
}

export interface PaymentMethodRevenueDto {
  paymentMethod: string
  ordersCount: number
  totalRevenue: number
}

export interface ProductsSummaryDto {
  totalRevenue: number
  totalQuantity: number
  uniqueProducts: number
  averagePrice: number
}

export interface ProductReportRowDto {
  id: number
  name: string
  sku: string
  currentPrice: number
  stock: number
  categoryName: string | null
  totalQuantity: number
  totalRevenue: number
  totalOrders: number
  averagePrice: number
}

export interface CategoryRevenueDto {
  id: number
  name: string
  productsCount: number
  totalQuantity: number
  totalRevenue: number
}

export interface PaymentMethodsSummaryDto {
  totalOrders: number
  totalRevenue: number
  totalPaid: number
  totalPending: number
  totalFailed: number
}

export interface PaymentMethodDetailDto {
  paymentMethod: string
  ordersCount: number
  totalRevenue: number
  paidOrders: number
  pendingOrders: number
  failedOrders: number
  averageOrderValue: number
  successRate: number
}

export interface PaymentStatusDistributionDto {
  paymentStatus: string
  count: number
  totalAmount: number
}

// En minúsculas, como los envía el servidor (al guardar los acepta igual).
export type ShippingRateType = 'flat' | 'weight_based' | 'price_based' | 'free'
export type ShippingMethodKind = 'courier' | 'pickup' | 'custom'
export type ShippingCarrier = 'CHILEXPRESS' | 'CORREOS_CHILE'

export interface ShippingZoneDto {
  id: number
  name: string
  description: string | null
  regions: string[]
  communes: string[]
  active: boolean
  sortOrder: number
  // Regiones o comunas que el catálogo no reconoce: zonas escritas a mano antes de él. No cuentan para
  // la cobertura ni el cobro hasta que la zona se edite.
  unrecognized: string[]
}

export interface ShippingZoneRequest {
  name: string
  description: string | null
  regions: string[]
  communes: string[]
  active: boolean
  sortOrder: number
}

export interface ShippingMethodDto {
  id: number
  name: string
  code: string
  description: string | null
  type: ShippingMethodKind
  hasApiIntegration: boolean
  carrier: ShippingCarrier | null
  credentialsSet: Record<string, boolean>
  minDeliveryDays: number | null
  maxDeliveryDays: number | null
  active: boolean
  sortOrder: number
  ratesCount: number
  // V47. El comprador elige el día de entrega o de retiro.
  deliveryDateEnabled: boolean
  // MONDAY…SUNDAY, de lunes a domingo.
  deliveryWeekdays: Weekday[]
  // Días corridos de preparación.
  deliveryLeadDays: number
  // HH:mm; desde esa hora, hoy ya no cuenta. null: sin hora de corte.
  deliveryCutoffTime: string | null
  // Hasta cuántos días adelante se puede elegir.
  deliveryWindowDays: number
}

export type Weekday = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY'

export interface ShippingMethodRequest {
  name: string
  code: string
  description: string | null
  type: ShippingMethodKind
  hasApiIntegration: boolean
  carrier: ShippingCarrier | null
  minDeliveryDays: number | null
  maxDeliveryDays: number | null
  active: boolean
  sortOrder: number
  // V47. Si no vienen, no cambian. La hora de corte vacía la quita.
  deliveryDateEnabled?: boolean
  deliveryWeekdays?: Weekday[]
  deliveryLeadDays?: number
  deliveryCutoffTime?: string
  deliveryWindowDays?: number
}

// V47. Un día sin entregas ni retiros de la tienda (AAAA-MM-DD).
export interface DeliveryClosedDate {
  id: number
  date: string
}

export interface ShippingRateDto {
  id: number
  methodId: number
  methodName: string
  zoneId: number
  zoneName: string
  name: string
  rateType: ShippingRateType
  flatRate: number | null
  weightRatePerKg: number | null
  baseWeightRate: number | null
  minOrderAmount: number | null
  maxOrderAmount: number | null
  minWeight: number | null
  maxWeight: number | null
  freeShippingThreshold: number | null
  active: boolean
  sortOrder: number
}

export interface ShippingRateRequest {
  methodId: number
  zoneId: number
  name: string
  rateType: ShippingRateType
  flatRate: number | null
  weightRatePerKg: number | null
  baseWeightRate: number | null
  minOrderAmount: number | null
  maxOrderAmount: number | null
  minWeight: number | null
  maxWeight: number | null
  freeShippingThreshold: number | null
  active: boolean
  sortOrder: number
}

export interface RoleRefDto {
  id: number
  name: string
}

export interface AdminUserDto {
  id: number
  name: string
  email: string
  phone: string | null
  avatar: string | null
  active: boolean
  lastLoginAt: string | null
  notes: string | null
  roles: RoleRefDto[]
  createdAt: string
  // PROD-06: hay una invitación viva que nadie ha aceptado. Distingue a un invitado que todavía no ha
  // entrado de un administrador normal, que es lo que decide si se le puede reenviar. El token no viaja.
  invitationPending: boolean
  // Ya calculada por el servidor (AdminInvitationPolicy), para que el panel no lleve su propia copia del
  // plazo. Null cuando no hay invitación pendiente.
  invitationExpiresAt: string | null
}

export interface PermissionDto {
  id: number
  name: string
}

export interface RoleDto {
  id: number
  name: string
  guardName: string
  permissions: PermissionDto[]
}

export interface RoleRequest {
  name: string
  permissionIds: number[]
}

export type CustomerAccountStatus = 'GUEST' | 'INVITED' | 'ACTIVE'

export interface AdminCustomerSummaryDto {
  id: number
  email: string
  firstName: string
  lastName: string
  phone: string | null
  accountStatus: CustomerAccountStatus
  ordersCount: number
  createdAt: string
}

export interface AdminCustomerStatsDto {
  totalCustomers: number
  withOrders: number
  newThisMonth: number
}

export interface ShippingAddressDto {
  id: number
  firstName: string
  lastName: string
  company: string | null
  addressLine1: string
  addressLine2: string | null
  city: string
  state: string | null
  postalCode: string | null
  country: string
  phone: string | null
  isDefault: boolean
}

export interface AdminCustomerOrderStatsDto {
  totalOrders: number
  totalSpent: number
  averageOrder: number
  completedOrders: number
}

export interface AdminCustomerDetailDto {
  id: number
  email: string
  firstName: string
  lastName: string
  phone: string | null
  accountStatus: CustomerAccountStatus
  addresses: ShippingAddressDto[]
  stats: AdminCustomerOrderStatsDto
  createdAt: string
}

export type CouponType = 'percentage' | 'fixed'

export interface CouponDto {
  id: number
  code: string
  name: string
  description: string | null
  type: CouponType
  value: number
  minimumPurchase: number | null
  maximumDiscount: number | null
  startsAt: string | null
  expiresAt: string | null
  usageLimit: number | null
  usageLimitPerCustomer: number | null
  timesUsed: number
  active: boolean
  createdAt: string
}

export interface CouponRequest {
  code: string
  name: string
  description: string | null
  type: CouponType
  value: number
  minimumPurchase: number | null
  maximumDiscount: number | null
  startsAt: string | null
  expiresAt: string | null
  usageLimit: number | null
  usageLimitPerCustomer: number | null
  active: boolean
}

export interface AdminOrderSummary {
  id: number
  orderNumber: string
  customerEmail: string
  customerFirstName: string
  customerLastName: string
  status: string
  paymentStatus: string
  fulfillmentStatus: string
  total: number
  itemsCount: number
  createdAt: string
  // GAP-03: cobrada sin stock para alguna línea; no se despacha hasta reponer o liberar.
  stockShortage: boolean
  // V47. El día de entrega o de retiro que eligió (AAAA-MM-DD); null si su envío no lo pedía.
  deliveryDate: string | null
}

export interface AdminOrderItem {
  id: number
  productId: number | null
  productName: string
  productSku: string | null
  variationId: number | null
  quantity: number
  price: number
  subtotal: number
  // GAP-03: esta línea es la que no se pudo descontar al confirmar el pago.
  stockMissing: boolean
  // S7: unidades que quedan por devolver, y lo que el comprador pagó por ellas (IVA incluido).
  refundableQuantity: number
  refundableAmount: number
}

// S7. Qué se devuelve en un reembolso por productos; el monto lo calcula el servidor.
export interface RefundGoods {
  lines: { orderItemId: number; quantity: number }[]
  returnShipping: boolean
  restock: boolean
}

export interface AdminOrderDetail {
  id: number
  orderNumber: string
  customerId: number | null
  customerEmail: string
  customerFirstName: string
  customerLastName: string
  customerPhone: string | null
  // S12: el RUT que dio el comprador para su boleta (12345678-5); null = consumidor final.
  buyerTaxId: string | null
  status: string
  paymentStatus: string
  fulfillmentStatus: string
  subtotal: number
  discountAmount: number
  shippingCost: number
  taxAmount: number
  total: number
  paymentMethod: string | null
  trackingNumber: string | null
  trackingUrl: string | null
  shippingAddress: AddressDto | null
  billingAddress: AddressDto | null
  shippingRegion: string | null
  shippingCommune: string | null
  shippingPostalCode: string | null
  customerNotes: string | null
  notes: string | null
  items: AdminOrderItem[]
  createdAt: string
  shippedAt: string | null
  deliveredAt: string | null
  // G4: lo ya devuelto. El saldo (total - refundedAmount) es lo que queda por reembolsar.
  refundedAmount: number
  refunds: AdminOrderRefund[]
  // GAP-03: el backend rechaza enviar, entregar o guardar el seguimiento mientras sea true.
  stockShortage: boolean
  // GAP-05: con precios con IVA incluido, subtotal y descuento van con IVA y taxAmount está contenido, no se suma.
  taxIncluded: boolean
  // Etapa 5 por rubro: cómo eligió recibirlo el comprador; null si la tienda no cobraba envío. Con `pickup` lo retira en la
  // tienda, y la dirección es solo la suya.
  shippingMethod: string | null
  pickup: boolean
  // V47. El día de entrega o de retiro que eligió (AAAA-MM-DD); null si su envío no lo pedía.
  deliveryDate: string | null
  // S12: el documento tributario que emitió el POS por la venta web, uno por empresa.
  posDocuments: AdminOrderPosDocument[]
  // S7: lo que queda por devolver del envío.
  refundableShipping: number
}

export interface AdminOrderPosDocument {
  id: number
  companyId: number
  saleId: number | null
  // 999, 39 o 41; null mientras el DTE está pendiente (expectedType dice cuál será).
  type: number | null
  expectedType: number | null
  folio: number | null
  status: 'PENDIENTE' | 'EMITIDO' | 'ERROR' | 'ANULADO'
  siiStatus: string | null
  issuedAt: string | null
  errorMessage: string | null
  updatedAt: string
  // S12: la tienda ya trajo el PDF del POS y se puede descargar.
  pdfAvailable: boolean
  // Contrato v2 §9: las notas de crédito (tipo 61) de las devoluciones de esta venta, por número de reversa.
  creditNotes: AdminOrderPosCreditNote[]
}

export interface AdminOrderPosCreditNote {
  id: number
  // La R<n> de la reversa: el orden de las devoluciones de la orden.
  reversalSeq: number
  folio: number | null
  status: 'PENDIENTE' | 'EMITIDO' | 'ERROR'
  total: number
  siiStatus: string | null
  issuedAt: string | null
  errorMessage: string | null
  // Si la tienda ya trajo del POS el PDF de la nota.
  pdfAvailable: boolean
}

export interface AdminOrderRefund {
  id: number
  amount: number
  // FULL y PARTIAL los hizo este sistema contra la pasarela; EXTERNAL es un reembolso hecho fuera y
  // registrado a mano, y por eso no trae referencia de pasarela.
  type: 'FULL' | 'PARTIAL' | 'EXTERNAL'
  // GAP-02: PENDING es un resultado que no se conoce (la pasarela pudo haber devuelto); su importe
  // sigue contando en refundedAmount hasta que alguien lo resuelva.
  status: 'PENDING' | 'COMPLETED' | 'FAILED'
  gatewayReference: string | null
  reason: string | null
  userName: string | null
  createdAt: string
}

// GAP-02: lo que se comprobó en la pasarela al resolver un reembolso PENDING.
export type RefundResolution = 'COMPLETED' | 'FAILED'

export interface AdminOrderStats {
  all: number
  pending: number
  paid: number
  processing: number
  shipped: number
  cancelled: number
  // GAP-03: cobradas sin stock que esperan reposición, liberación o reembolso.
  stockShortage: number
  // GAP-04: entregas del outbox (venta al POS, correos) que fallaron y esperan revisión en «Envíos fallidos».
  outboxFailed: number
}

export type OutboxType =
  | 'POS_ORDER'
  | 'ORDER_PLACED_EMAIL'
  | 'ORDER_CONFIRMATION_EMAIL'
  | 'CUSTOMER_INVITATION_EMAIL'
  // IMP-06: los correos de acceso del panel, que no cuelgan de una orden sino de un usuario.
  | 'ADMIN_INVITATION_EMAIL'
  | 'PASSWORD_RESET_EMAIL'
  // S12: traer del POS el PDF de la boleta de una venta web.
  | 'POS_DOCUMENT_PDF'
  | 'POS_CREDIT_NOTE_PDF'
  | 'SALE_DOCUMENT_EMAIL'
  // F4 (S2): un cambio de nombre, SKU o precio enviado a UvoPOS desde la ficha del producto.
  | 'POS_CATALOG_COMMAND'

// GAP-04. Una entrega del outbox que falló de forma definitiva (OutboxFailureDto). IMP-06: también un correo de
// acceso, que trae el destinatario en vez de la orden.
export interface OutboxFailure {
  id: number
  type: OutboxType
  channel: 'POS' | 'MAIL' | 'ACCESS' | 'DOCUMENT' | 'CATALOG'
  storeId: number
  orderId: number | null
  orderNumber: string | null
  companyId: number | null
  userId: number | null
  recipientEmail: string | null
  attempts: number
  lastError: string | null
  createdAt: string
  updatedAt: string | null
  // Una venta que pudo haber llegado al POS: reintentarla sin revisarlo puede emitir un segundo documento.
  uncertain: boolean
  // Anterior al outbox y sin empresa: solo se puede marcar resuelta.
  legacy: boolean
}

export type PaymentGateway = 'STRIPE' | 'WEBPAY' | 'MERCADOPAGO'

export interface PaymentGatewayConfigDto {
  id: number
  gateway: PaymentGateway
  enabled: boolean
  credentialsSet: Record<string, boolean>
}

// IMP-02 / IMP-07. Si la plataforma deja activar la pasarela (WEBPAY_ENABLED, STRIPE_ENABLED, MERCADOPAGO_ENABLED).
// `reason` es null si está disponible.
export interface PaymentGatewayAvailability {
  gateway: PaymentGateway
  available: boolean
  reason: string | null
}

/** IMP-07. Lo que guarda el panel de la transferencia bancaria; vacío vale «sin dato». */
export interface BankTransferUpdate {
  enabled: boolean
  holderName: string
  holderRut: string
  bankName: string
  accountType: BankAccountType | null
  accountNumber: string
  noticeEmail: string
  instructions: string
  paymentWindowHours: number
}

/** Un grupo de la lista de bancos e instituciones de la transferencia («Bancos», «Cooperativas y prepago»). */
export interface TransferInstitutionGroup {
  name: string
  institutions: string[]
}

export interface HomeBannerDto {
  id: number
  title: string | null
  subtitle: string | null
  description: string | null
  image: string | null
  mobileImage: string | null
  ctaText: string | null
  ctaLink: string | null
  ctaNewTab: boolean
  ctaSecondaryText: string | null
  ctaSecondaryLink: string | null
  textPosition: 'left' | 'center' | 'right'
  textColor: 'light' | 'dark'
  overlayColor: string | null
  overlayOpacity: number
  active: boolean
  sortOrder: number
}

// Mirrors GeneralSettingsDto — GET response only. Secrets are never returned in plaintext, only a
// "*Configured" flag (same pattern as PaymentGatewayConfigDto.credentialsSet). See
// GeneralSettingsUpdateRequest for the PUT body.
export interface GeneralSettingsDto {
  storeName: string
  storeEmail: string
  storePhone: string
  adminEmail: string
  currency: string
  currencySymbol: string
  taxRate: string
  pricesIncludeTax: boolean
  shippingEnabled: boolean
  defaultShippingCost: string
  freeShippingEnabled: boolean
  freeShippingThreshold: string
  allowGuestCheckout: boolean
  requirePhone: boolean
  requireCompany: boolean
  stripePublicKey: string
  stripeSecretKeyConfigured: boolean
  stripeEnabled: boolean
  posApiUrl: string
  // IMP-08. La empresa del POS y los key_id vigentes de las dos llaves (no son secretos); de los secretos, nada.
  // posConnectionActive dice si la conexión tiene sus dos llaves y está activa.
  posCompanyId: number | null
  posOutboundKeyId: string | null
  posInboundKeyId: string | null
  posConnectionActive: boolean
  posSyncEnabled: boolean
  // PROD-12, solo lectura: si esta instalación tiene la integración POS habilitada. En false,
  // posSyncEnabled no decide nada y el formulario lo dice en vez de ofrecer un interruptor sin efecto.
  posIntegrationAvailable: boolean
  metaTitle: string
  metaDescription: string
  metaKeywords: string
  facebookUrl: string
  instagramUrl: string
  twitterUrl: string
}

// Mirrors GeneralSettingsUpdateRequest — PUT body. Secret fields are write-only: blank/omitted
// means "leave the stored value unchanged" (see SettingsServiceImpl.setSecret).
export interface GeneralSettingsUpdateRequest
  extends Omit<
    GeneralSettingsDto,
    | 'stripeSecretKeyConfigured'
    | 'posIntegrationAvailable'
    | 'posConnectionActive'
    | 'posOutboundKeyId'
    | 'posInboundKeyId'
  > {
  stripeSecretKey: string
  // IMP-08. Cada llave: su key_id y su secreto base64. Un secreto en blanco deja la llave como está; un key_id
  // nuevo con su secreto es una rotación (la anterior sigue viva 7 días).
  posOutboundKeyId: string
  posOutboundSecret: string
  posInboundKeyId: string
  posInboundSecret: string
}

// IMP-08. Mirrors PosConnectionKeyService.KeyView — una llave de la conexión con UvoPOS, sin su secreto.
export type PosKeyDirection = 'OUTBOUND' | 'INBOUND'

export interface PosConnectionKeyView {
  direction: PosKeyDirection
  keyId: string
  createdAt: string
  retiresAt: string | null
  revokedAt: string | null
  usable: boolean
}

// IMP-08. Mirrors PosVariantLinkService.Link — qué Producto del POS es cada variante.
export interface PosVariantLink {
  variationId: number
  posProductId: number
}

// POS-4. Mirrors PosReconciliationSummary — lo que devuelve "Resincronizar con UvoPOS".
export interface PosResyncSummary {
  checked: number
  stockCorrected: number
  catalogCorrected: number
  // Distintos del POS pero con una venta web que el POS todavía no tiene: quedan para la próxima pasada.
  pendingInFlight: number
  changedMeanwhile: number
  missingInPos: number
  failedConnections: number
  errors: string[]
  // S9 (conexión v2): cambios del POS que no habían llegado, y cambios de la tienda sin respuesta que se cerraron.
  changesApplied?: number
  commandsResolved?: number
}

// Mirrors StoreSettingsDto — branding (logo/colors) + home page section toggles.
export interface StoreSettingsDto {
  id: number | null
  storeName: string
  storeDescription: string | null
  storeLogo: string | null
  storeFavicon: string | null
  primaryColor: string
  secondaryColor: string
  accentColor: string
  darkColor: string
  showHero: boolean
  heroAutoplaySpeed: number
  showCategories: boolean
  categoriesTitle: string | null
  categoriesLimit: number
  showNewProducts: boolean
  newProductsTitle: string | null
  newProductsLimit: number
  newProductsDays: number
  showFeaturedProducts: boolean
  featuredProductsTitle: string | null
  featuredProductsLimit: number
  showDeals: boolean
  dealsTitle: string | null
  dealsLimit: number
  showBenefits: boolean
  benefit1Icon: string | null
  benefit1Title: string | null
  benefit1Description: string | null
  benefit2Icon: string | null
  benefit2Title: string | null
  benefit2Description: string | null
  benefit3Icon: string | null
  benefit3Title: string | null
  benefit3Description: string | null
  benefit4Icon: string | null
  benefit4Title: string | null
  benefit4Description: string | null
  contactEmail: string | null
  contactPhone: string | null
  whatsappNumber: string | null
  facebookUrl: string | null
  instagramUrl: string | null
  twitterUrl: string | null
  tiktokUrl: string | null
  metaTitle: string | null
  metaDescription: string | null
  metaKeywords: string | null
  // GAP-18. Se publican en las páginas legales y en el pie de la tienda.
  legalName: string | null
  legalTaxId: string | null
  legalAddress: string | null
  withdrawalRightExcluded: boolean
}

// V56. El correo de la tienda a sus compradores: su SMTP, el servicio de la plataforma o ninguno.
export type StoreMailMode = 'NONE' | 'OWN_SMTP' | 'PLATFORM'
export type SmtpSecurity = 'STARTTLS' | 'SSL' | 'NONE'

export interface MailPlan {
  id: number
  code: string
  name: string
  monthlyQuota: number
  monthlyPrice: number
  active: boolean
}

export interface MailSubscription {
  id: number
  planId: number
  planName: string
  monthlyQuota: number
  monthlyPrice: number
  status: 'ACTIVE' | 'CANCELLED'
  startedAt: string
  cancelledAt: string | null
  endsAt: string | null
}

export interface StoreMail {
  mode: StoreMailMode
  smtpHost: string | null
  smtpPort: number | null
  smtpSecurity: SmtpSecurity | null
  smtpUsername: string | null
  smtpPasswordSet: boolean
  fromEmail: string | null
  fromName: string | null
  replyTo: string | null
  sendSaleDocument: boolean
  senderDomain: string | null
  subscription: MailSubscription | null
  period: string
  usedThisMonth: number
  plans: MailPlan[]
  platformAvailable: boolean
  /** Solo en desarrollo y E2E: deja elegir un SMTP sin cifrar. */
  localRelayAllowed: boolean
  /** V65: el correo gratuito de la plataforma, que la tienda usa sin servicio propio (modo NONE). */
  freeService: FreeMailStatus
}

export interface FreeMailStatus {
  /** La plataforma lo tiene encendido. */
  enabled: boolean
  /** Esta tienda puede usarlo: encendido y sin exclusión. */
  available: boolean
  /** La plataforma sacó a esta tienda del servicio gratuito. */
  excluded: boolean
  monthlyLimit: number
  usedThisMonth: number
  limitReached: boolean
}

export interface StoreMailUpdate {
  mode: StoreMailMode
  smtpHost: string
  smtpPort: number | null
  smtpSecurity: SmtpSecurity | null
  smtpUsername: string
  /** Vacío conserva la guardada. */
  smtpPassword: string
  fromEmail: string
  fromName: string
  replyTo: string
  sendSaleDocument: boolean
}

export interface StoreMailTestResult {
  sent: boolean
  message: string
}

// F3 (contrato v2 §11). El derecho de uso de la tienda según su suscripción en UvoPOS. `ACTIVA` también cuando la
// tienda no lo recibe (`managed` false).
export type BillingState = 'ACTIVA' | 'AVISO' | 'RESTRINGIDA' | 'SUSPENDIDA' | 'BAJA'

export interface StoreBilling {
  state: BillingState
  managed: boolean
  /** El último derecho lleva más de 72 h vencido: la restricción viene de no poder confirmarlo, no del cobro. */
  stale: boolean
  since: string | null
  restrictAt: string | null
  suspendAt: string | null
  retentionUntil: string | null
  /** Fecha (AAAA-MM-DD) hasta la que UvoPOS prorrogó el pago. */
  graceUntil: string | null
  checkedAt: string | null
}
