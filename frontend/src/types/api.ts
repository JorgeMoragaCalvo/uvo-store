// Mirrors the Spring Boot DTOs (Jackson serializes records field-by-field, same camelCase names) —
// see src/main/java/org/uvo/uvostore/service/**/*Dto.java
//
// M5: Product, ProductImage and ProductVariation were each declared twice — here and in
// admin/types/admin.ts as ProductDto/ProductImageDto/ProductVariationDto — with identical fields
// (23/23, 5/5, 14/14) but four disagreements about what can be null, and neither file had all
// four right. They are the same DTO, so they are one type now: this file is the definition and
// admin.ts re-exports it under the names the panel already imports.

export interface CategoryRef {
  id: number
  name: string
  slug: string
}

// Etapa 2 por rubro. La marca de un producto: solo su nombre, y el slug con que la tienda filtra (`/shop?brand=nike`).
export interface BrandRef {
  id: number
  name: string
  slug: string
}

// Etapa 2 por rubro. Un dato que el comprador lee («Material: Algodón»). Un nombre puede venir varias veces, con otro valor.
export interface ProductSpec {
  name: string
  value: string
}

export interface ProductImage {
  id: number
  url: string
  // M5: not nullable. ProductImageDto builds it as publicUrl(imagePath) and product_images.image_path
  // is NOT NULL, so there is no path where this comes back null.
  thumbnail: string
  alt: string | null
  isFeatured: boolean
}

export interface ProductVariation {
  id: number
  productId: number
  sku: string
  price: number
  compareAtPrice: number | null
  formattedPrice: string
  stock: number
  inStock: boolean
  weight: number | null
  image: string | null
  active: boolean
  attributes: Record<string, string>
  attributeIds: Record<string, number>
  createdAt: string
}

export interface Product {
  id: number
  name: string
  slug: string
  shortDescription: string | null
  description: string | null
  productType: 'simple' | 'variable' // backend serializes Product.productType.name().toLowerCase()
  // M5: both are nullable in Java (String sku, BigDecimal price) and genuinely null for a variable
  // product, which carries its sku and price on each variation instead. This file claimed they were
  // always present; the admin copy of the same DTO had it right.
  sku: string | null
  // F11: `price` es el precio vigente (con la oferta aplicada) y `compareAtPrice` el habitual cuando hay
  // algo que tachar, o null. Mismo convenio que ProductVariation.
  price: number | null
  compareAtPrice: number | null
  formattedPrice: string
  stock: number
  inStock: boolean
  manageStock: boolean
  featuredImage: string | null
  images: ProductImage[]
  active: boolean
  featured: boolean
  metaTitle: string | null
  metaDescription: string | null
  category: CategoryRef | null
  brand: BrandRef | null
  variations: ProductVariation[]
  variationsCount: number | null
  // Etapa 1 por rubro: los grupos de la ficha (Color, Talla) con los valores de las variantes activas, ya ordenados
  // por el backend (VariantOptions). Vacío en un producto simple.
  variantOptions: VariantOption[]
  // Las características, en el orden que eligió el comerciante.
  specs: ProductSpec[]
  // Etapa 5 por rubro: la guía de tallas de su categoría, o la heredada de la categoría padre. Solo viene en la ficha
  // (getBySlug); en los listados es null.
  sizeGuide: SizeGuide | null
  // En kg. Solo en un producto simple: con variantes, cada una trae el suyo.
  weight: number | null
  // No se despacha: si va en el carrito, todo el pedido se retira.
  pickupOnly: boolean
  createdAt: string
  updatedAt: string
}

export interface SizeGuide {
  image: string
  // Las indicaciones del comerciante, con sus saltos de línea.
  text: string | null
}

// Etapa 1 por rubro. `type` decide cómo se dibuja: círculos de color, botones o una lista desplegable.
export type AttributeType = 'select' | 'button' | 'swatch'

export interface VariantOptionValue {
  id: number
  value: string
  slug: string
  colorHex: string | null
  sortOrder: number
}

export interface VariantOption {
  id: number
  name: string
  // La clave de `ProductVariation.attributeIds`.
  slug: string
  type: AttributeType
  values: VariantOptionValue[]
}

export interface Page<T> {
  content: T[]
  totalElements: number
  totalPages: number
  number: number
  size: number
}

export interface Category {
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
  // Productos activos asignados directamente a la categoría.
  productsCount: number
}

export interface AttributeValue {
  id: number
  attributeId: number
  value: string
  slug: string
  colorHex: string | null
  sortOrder: number
}

export interface Attribute {
  id: number
  name: string
  slug: string
  type: AttributeType
  values: AttributeValue[]
}

// Etapa 3 por rubro. Una opción de un filtro de la tienda: `key` va en la URL y `count` es cuántos productos salen al
// marcarla, con los demás filtros que ya están puestos.
export interface FacetOption {
  key: string
  name: string
  colorHex: string | null
  count: number
}

// Mirrors FacetGroupDto. `type` es null en una característica.
export interface FacetGroup {
  key: string
  name: string
  type: AttributeType | null
  options: FacetOption[]
}

// Mirrors ProductFacetsDto.
export interface ProductFacets {
  brands: FacetOption[]
  attributes: FacetGroup[]
  specs: FacetGroup[]
}

// Los filtros que reciben por igual el listado de productos y sus conteos.
export interface ProductFilterParams {
  search?: string
  category?: string
  // Slugs de marca. Se combinan con «o», igual que los valores de un mismo atributo o característica.
  brand?: string[]
  // `atributo:valor`, por sus slugs: `talla:m`.
  attr?: string[]
  // `característica:valor`, por sus claves: `material:algodon`.
  spec?: string[]
  type?: 'SIMPLE' | 'VARIABLE'
  featured?: boolean
  in_stock?: boolean
  is_new?: boolean
  on_sale?: boolean
  min_price?: number
  max_price?: number
}

export interface ProductSearchParams extends ProductFilterParams {
  sort_by?: 'name' | 'price' | 'createdAt' | 'stock'
  sort_order?: 'asc' | 'desc'
  per_page?: number
  page?: number
}

export interface CartItemInput {
  id: number
  type: 'product' | 'variation'
  quantity: number
}

export interface CartCalculationResult {
  subtotalWithoutTax: number
  subtotalWithTax: number
  shippingCost: number
  taxAmount: number
  discountAmount: number
  total: number
  pricesIncludeTax: boolean
  taxRate: number
  freeShippingThreshold: number | null
  shippingEnabled: boolean
  // A7. shippingAvailable=false means the store ships but not to this region/commune — it must be
  // rendered as "no delivery here", never as free shipping. couponApplied=false with a code
  // entered means the code was rejected.
  shippingAvailable: boolean
  couponApplied: boolean
  // Etapa 5 por rubro. Las formas de recibir el pedido en ese destino; la primera es la que viene marcada. Vacía sin
  // destino, sin cobertura o con el envío apagado.
  shippingOptions: ShippingOption[]
  // La que se cobró en `shippingCost`: la pedida, o la marcada si no se pidió o ya no se ofrece.
  shippingMethodId: number | null
  // Los productos del carrito que solo se retiran en tienda (ids de producto, también para una variante).
  pickupOnlyProductIds: number[]
}

export interface ShippingOption {
  methodId: number
  name: string
  // En un retiro, dónde y cuándo.
  description: string | null
  pickup: boolean
  cost: number
  // null si el comerciante no puso días.
  deliveryTime: string | null
  // V47. Los días que se pueden elegir (AAAA-MM-DD), en orden; null si el método no pide el día. Vacía si lo pide y no queda
  // ninguno: con ella no se puede confirmar.
  deliveryDates: string[] | null
}

// One region the store delivers to, with the communes a buyer can pick in it — never empty: a region
// covered whole lists all its communes from the catalogue. Names are canonical (see GeoCatalog and
// ShippingCoverageDto on the backend), and the checkout always asks for one.
export interface ShippingCoverage {
  region: string
  communes: string[]
}

// GAP-18. GET /api/v1/shipping/methods: los métodos que el checkout llega a ofrecer, para la política de envíos.
export interface PublicShippingMethod {
  name: string
  description: string | null
  minDeliveryDays: number | null
  maxDeliveryDays: number | null
  pickup: boolean
}

// Catálogo de regiones y comunas de Chile (GET /api/v1/geo/regions), de norte a sur.
export interface GeoCommune {
  code: string
  name: string
}

export interface GeoRegion {
  code: string
  name: string
  communes: GeoCommune[]
}

export interface CartValidatedItem {
  id: number
  type: string
  name: string
  variation: Record<string, string> | null
  price: number
  stock: number
  image: string | null
  maxQuantity: number
}

export interface CartValidationResult {
  valid: boolean
  items: CartValidatedItem[]
  errors: Record<string, string>
}

export interface CheckoutCustomer {
  email: string
  firstName: string
  lastName: string
  phone: string
  // S12: opcional. Con él la boleta sale a nombre del comprador; sin él, a consumidor final.
  taxId?: string
}

export interface CheckoutAddress {
  addressLine1: string
  addressLine2?: string
  city: string
  state: string
  postalCode?: string
  country: string
}

export interface CheckoutRequestPayload {
  customer: CheckoutCustomer
  shippingAddress: CheckoutAddress
  region?: string
  commune?: string
  items: CartItemInput[]
  couponCode?: string
  paymentMethod: 'manual' | 'stripe' | 'webpay' | 'mercadopago'
  customerNotes?: string
  // GAP-07: el total que el comprador vio al confirmar; si el backend cotiza otro, responde 409.
  expectedTotal?: number
  // Etapa 5 por rubro: cómo quiere recibirlo, de las `shippingOptions` de la cotización. Si ya no se ofrece, responde 409.
  shippingMethodId?: number
  // V47: el día de entrega o de retiro (AAAA-MM-DD), de los `deliveryDates` de esa opción. Si falta, 400; si ya no se
  // ofrece, 409.
  deliveryDate?: string
}

export interface OrderConfirmation {
  orderId: number
  orderNumber: string
  total: number
}

export interface CheckoutConfig {
  stripePublicKey: string | null
  stripeEnabled: boolean
  webpayEnabled: boolean
  mercadopagoEnabled: boolean
  shippingEnabled: boolean
  defaultShippingCost: number
  freeShippingEnabled: boolean
  freeShippingThreshold: number | null
  allowGuestCheckout: boolean
  requirePhone: boolean
  taxRate: number
  currency: string
  currencySymbol: string
  /** IMP-07. El pago manual: los datos de la transferencia y el plazo, o null si la tienda no la ofrece. */
  bankTransfer: BankTransfer | null
}

/** IMP-07. Los datos que la tienda publica para que le paguen por transferencia. */
export interface BankTransfer {
  enabled: boolean
  holderName: string | null
  holderRut: string | null
  bankName: string | null
  accountType: BankAccountType | null
  accountTypeLabel: string | null
  accountNumber: string | null
  noticeEmail: string | null
  instructions: string | null
  paymentWindowHours: number
}

export type BankAccountType = 'CORRIENTE' | 'VISTA' | 'AHORRO' | 'RUT'

export interface CheckoutSessionResult {
  sessionId: string
  url: string
}

export interface WebpayCreateResult {
  token: string
  url: string
}

export interface MercadoPagoPreferenceResult {
  preferenceId: string
  initPoint: string
}

export interface PaymentVerificationResult {
  sessionPaymentStatus: string
  orderId: number
  orderNumber: string
  orderPaymentStatus: string
}

export interface PublicStoreSettings {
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
  categoriesTitle: string
  categoriesLimit: number
  showNewProducts: boolean
  newProductsTitle: string
  newProductsLimit: number
  newProductsDays: number
  showFeaturedProducts: boolean
  featuredProductsTitle: string
  featuredProductsLimit: number
  showDeals: boolean
  dealsTitle: string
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
  currency: string
  currencySymbol: string
  taxRate: string
  pricesIncludeTax: boolean
  shippingEnabled: boolean
  defaultShippingCost: string
  freeShippingEnabled: boolean
  freeShippingThreshold: string
  // GAP-18. Identidad del vendedor para las páginas legales y el pie; null mientras no se configure.
  legalName: string | null
  // Sin puntos y con guion (12345678-5): se muestra con formatRut.
  legalTaxId: string | null
  legalAddress: string | null
  withdrawalRightExcluded: boolean
}

export interface HomeBanner {
  id: number
  title: string
  subtitle: string | null
  description: string | null
  image: string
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

export interface OrderTracking {
  orderNumber: string
  status: string
  paymentStatus: string
  fulfillmentStatus: string
  trackingNumber: string | null
  trackingUrl: string | null
  total: number
  itemsCount: number
  createdAt: string
  shippedAt: string | null
  deliveredAt: string | null
  // Etapa 5 por rubro: cómo se recibe (null si la tienda no cobraba envío) y, en un retiro, dónde y cuándo.
  shippingMethod: string | null
  pickup: boolean
  pickupInstructions: string | null
  // V47. El día de entrega o de retiro que eligió (AAAA-MM-DD); null si su envío no lo pedía.
  deliveryDate: string | null
  // S12: las boletas de la compra que emitió el POS. Un error de emisión llega como PENDIENTE.
  documents: OrderTrackingDocument[]
}

export interface OrderTrackingDocument {
  // 999, 39 o 41; null mientras la boleta está pendiente.
  type: number | null
  folio: number | null
  status: 'PENDIENTE' | 'EMITIDO' | 'ANULADO'
  issuedAt: string | null
  // Contrato v2 §9: las notas de crédito de las devoluciones; una con error se ve como PENDIENTE.
  creditNotes?: OrderTrackingCreditNote[]
}

export interface OrderTrackingCreditNote {
  folio: number | null
  status: 'PENDIENTE' | 'EMITIDO'
  total: number
  issuedAt: string | null
}
