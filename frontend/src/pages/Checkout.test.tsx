import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import Checkout from './Checkout'
import { useCartStore } from '@/stores/useCartStore'
import { useCheckoutStore } from '@/stores/useCheckoutStore'
import type { CartLine } from '@/stores/useCartStore'
import type {
  CartCalculationResult,
  CheckoutConfig,
  OrderConfirmation,
  Product,
  ShippingCoverage,
  ShippingOption,
  WebpayCreateResult,
} from '@/types/api'

const navigateMock = vi.fn()

vi.mock('react-router-dom', async (importOriginal) => {
  const actual = await importOriginal<typeof import('react-router-dom')>()
  return { ...actual, useNavigate: () => navigateMock }
})

vi.mock('@/services/api', () => ({
  default: {
    checkout: {
      getConfig: vi.fn(),
      createOrder: vi.fn(),
    },
    webpay: {
      create: vi.fn(),
    },
    payment: {
      createCheckoutSession: vi.fn(),
    },
    cart: {
      calculate: vi.fn(),
      validate: vi.fn(),
    },
    shipping: {
      coverage: vi.fn(),
    },
  },
}))

const product: Product = {
  id: 1,
  name: 'Producto de prueba',
  slug: 'producto-de-prueba',
  shortDescription: null,
  description: null,
  productType: 'simple',
  sku: 'SKU-1',
  price: 5000,
  compareAtPrice: null,
  formattedPrice: '$5.000',
  stock: 10,
  inStock: true,
  manageStock: true,
  featuredImage: null,
  images: [],
  active: true,
  featured: false,
  metaTitle: null,
  metaDescription: null,
  category: null,
  variations: [],
  variationsCount: null,
  variantOptions: [],
  brand: null,
  specs: [],
  sizeGuide: null,
  weight: null,
  pickupOnly: false,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
}

const line: CartLine = { id: 1, type: 'product', product, variation: null, quantity: 1 }

const baseConfig: CheckoutConfig = {
  stripePublicKey: null,
  stripeEnabled: false,
  webpayEnabled: false,
  mercadopagoEnabled: false,
  shippingEnabled: false,
  defaultShippingCost: 0,
  freeShippingEnabled: false,
  freeShippingThreshold: null,
  allowGuestCheckout: true,
  requirePhone: true,
  // IMP-07. El pago manual es una transferencia que la tienda configura.
  bankTransfer: {
    enabled: true,
    holderName: 'Comercial Ejemplo SpA',
    holderRut: '76123456-0',
    bankName: 'Banco Estado',
    accountType: 'VISTA',
    accountTypeLabel: 'Cuenta vista',
    accountNumber: '12345678',
    noticeEmail: 'pagos@ejemplo.cl',
    instructions: null,
    paymentWindowHours: 48,
  },
} as CheckoutConfig

// Catálogo de comunas: la cobertura trae siempre las comunas elegibles, con su nombre canónico.
const coverage: ShippingCoverage[] = [
  { region: 'Metropolitana de Santiago', communes: ['Providencia', 'Santiago'] },
  { region: 'Valparaíso', communes: ['Quilpué', 'Viña del Mar'] },
]

function calculation(overrides: Partial<CartCalculationResult> = {}): CartCalculationResult {
  return {
    subtotalWithoutTax: 5000,
    subtotalWithTax: 5000,
    shippingCost: 3990,
    taxAmount: 0,
    discountAmount: 0,
    total: 8990,
    pricesIncludeTax: false,
    taxRate: 0,
    freeShippingThreshold: null,
    shippingEnabled: true,
    shippingAvailable: true,
    couponApplied: false,
    shippingOptions: [],
    shippingMethodId: null,
    pickupOnlyProductIds: [],
    ...overrides,
  }
}

const despacho: ShippingOption = {
  methodId: 1,
  name: 'Despacho a domicilio',
  description: null,
  pickup: false,
  cost: 3990,
  deliveryTime: '2-4 días hábiles',
  deliveryDates: null,
}

const retiro: ShippingOption = {
  methodId: 2,
  name: 'Retiro en bodega',
  description: 'Av. Matta 1234. Lunes a viernes de 10:00 a 18:00.',
  pickup: true,
  cost: 0,
  deliveryTime: 'el mismo día',
  deliveryDates: null,
}

// Como el servidor: marca la primera y cobra la pedida.
function offer(options: ShippingOption[]) {
  return async (_items: unknown, region?: string, _commune?: string, _coupon?: string, requested?: number) => {
    if (!region) return calculation({ shippingAvailable: false, shippingCost: 0, total: 5000 })
    const applied = options.find((option) => option.methodId === requested) ?? options[0]
    return calculation({
      shippingOptions: options,
      shippingMethodId: applied.methodId,
      shippingCost: applied.cost,
      total: 5000 + applied.cost,
    })
  }
}

function renderCheckout(url = '/checkout') {
  return render(
    <MemoryRouter initialEntries={[url]}>
      <Checkout />
    </MemoryRouter>,
  )
}

async function fillContactStep(user: ReturnType<typeof userEvent.setup>) {
  await user.type(screen.getByPlaceholderText('Email'), 'cliente@test.local')
  await user.type(screen.getByPlaceholderText('Nombre'), 'Juan')
  await user.type(screen.getByPlaceholderText('Apellido'), 'Pérez')
  await user.type(screen.getByPlaceholderText('Teléfono'), '+56911111111')
  await user.click(screen.getByRole('button', { name: /continuar/i }))
}

// Región and Comuna are pickers now, not free text: zone matching is an exact string compare
// against what the admin configured, so a typed value would essentially never match.
async function fillAddressStep(user: ReturnType<typeof userEvent.setup>) {
  await user.type(screen.getByPlaceholderText('Dirección'), 'Calle Falsa 123')
  await user.type(screen.getByPlaceholderText('Ciudad'), 'Santiago')
  await user.type(screen.getByPlaceholderText('Código postal (opcional)'), '8320000')
  await user.selectOptions(await screen.findByLabelText('Región'), 'Metropolitana de Santiago')
  await user.selectOptions(await screen.findByLabelText('Comuna'), 'Santiago')
  await user.click(screen.getByRole('button', { name: /continuar/i }))
}

describe('Checkout page', () => {
  beforeEach(async () => {
    localStorage.clear()
    navigateMock.mockClear()
    const api = (await import('@/services/api')).default
    vi.mocked(api.checkout.getConfig).mockResolvedValue(baseConfig)
    vi.mocked(api.shipping.coverage).mockResolvedValue(coverage)
    vi.mocked(api.cart.calculate).mockResolvedValue(calculation())
    vi.mocked(api.cart.validate).mockResolvedValue({ valid: true, items: [], errors: {} })
    useCartStore.setState({ ...useCartStore.getInitialState(), items: [line] })
    useCheckoutStore.setState(useCheckoutStore.getInitialState())
    sessionStorage.clear()
  })

  it('names every contact field with a visible label', () => {
    renderCheckout()

    expect(screen.getByLabelText('Email')).toBeInTheDocument()
    expect(screen.getByLabelText('Nombre')).toBeInTheDocument()
    expect(screen.getByLabelText('Apellido')).toBeInTheDocument()
    expect(screen.getByLabelText('Teléfono')).toBeInTheDocument()
    expect(screen.getByLabelText('Código de descuento')).toBeInTheDocument()
  })

  it('ties a validation error to its field', async () => {
    const user = userEvent.setup()
    renderCheckout()

    await user.type(screen.getByLabelText('Email'), 'malo')
    await user.click(screen.getByRole('button', { name: /continuar/i }))

    const email = screen.getByLabelText('Email')
    await vi.waitFor(() => expect(email).toHaveAttribute('aria-invalid', 'true'))
    expect(email).toHaveAccessibleDescription('Ingresa un email válido')
  })

  it('shows which cart line ran out of stock before the customer reaches «Confirmar»', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.cart.validate).mockResolvedValue({
      valid: false,
      items: [],
      errors: { 'items.0': 'Producto agotado' },
    })

    renderCheckout()

    const alert = await screen.findByText(/necesitan atención/i)
    expect(alert.parentElement).toHaveTextContent('Producto de prueba: Producto agotado')
    expect(screen.getByRole('link', { name: /revisar el carrito/i })).toHaveAttribute('href', '/cart')
  })

  describe('volver de la pasarela sin pagar', () => {
    // Compra con Stripe y sale a la pasarela. Es una navegación de página completa: al volver, los stores nacen vacíos y solo
    // queda lo guardado en sessionStorage.
    async function leaveForStripe(user: ReturnType<typeof userEvent.setup>) {
      const api = (await import('@/services/api')).default
      vi.mocked(api.checkout.getConfig).mockResolvedValue({ ...baseConfig, stripeEnabled: true })
      vi.mocked(api.checkout.createOrder).mockReset()
      vi.mocked(api.checkout.createOrder).mockResolvedValue({ orderId: 7, orderNumber: 'ORD-7', total: 8990 })
      vi.mocked(api.payment.createCheckoutSession).mockReset()
      vi.mocked(api.payment.createCheckoutSession).mockResolvedValue({ sessionId: 's', url: 'https://stripe.test/pay' })
      const first = renderCheckout()
      await fillContactStep(user)
      await fillAddressStep(user)
      await user.click(await screen.findByRole('button', { name: /confirmar pedido/i }))
      await vi.waitFor(() => expect(api.payment.createCheckoutSession).toHaveBeenCalledTimes(1))
      first.unmount()
      useCartStore.setState({ ...useCartStore.getInitialState(), items: [line] })
      useCheckoutStore.setState(useCheckoutStore.getInitialState())
      return api
    }

    beforeEach(() => {
      const assign = vi.spyOn(window, 'location', 'get').mockReturnValue({ ...window.location, href: '' } as Location)
      return () => assign.mockRestore()
    })

    // PROD-24b. Antes la vuelta de la pasarela caía en el paso 1, vacío y sin aviso.
    it('resumes at the payment step and pays the same order when nothing changed', async () => {
      const user = userEvent.setup()
      const api = await leaveForStripe(user)

      renderCheckout('/checkout?canceled=1')
      expect(await screen.findByRole('alert')).toHaveTextContent(/no se completó el pago/i)
      await user.click(await screen.findByRole('button', { name: /confirmar pedido/i }))

      await vi.waitFor(() => expect(api.payment.createCheckoutSession).toHaveBeenCalledTimes(2))
      expect(api.payment.createCheckoutSession).toHaveBeenLastCalledWith(7)
      expect(api.checkout.createOrder).toHaveBeenCalledTimes(1)
    })

    // Etapa 5 por rubro. Antes iba directo a pagar la orden guardada, con la dirección equivocada.
    it('tells the server about a corrected address before paying', async () => {
      const user = userEvent.setup()
      const api = await leaveForStripe(user)

      renderCheckout('/checkout?canceled=1')
      await screen.findByRole('button', { name: /confirmar pedido/i })
      await user.click(screen.getByRole('button', { name: /atrás/i }))
      const address = await screen.findByLabelText('Dirección')
      expect(address).toHaveValue('Calle Falsa 123')
      await user.clear(address)
      await user.type(address, 'Calle Verdadera 456')
      await user.click(screen.getByRole('button', { name: /continuar/i }))
      await user.click(await screen.findByRole('button', { name: /confirmar pedido/i }))

      await vi.waitFor(() => expect(api.payment.createCheckoutSession).toHaveBeenCalledTimes(2))
      expect(api.checkout.createOrder).toHaveBeenCalledTimes(2)
      expect(api.checkout.createOrder).toHaveBeenLastCalledWith(
        expect.objectContaining({ shippingAddress: expect.objectContaining({ addressLine1: 'Calle Verdadera 456' }) }),
      )
    })

    it('keeps the delivery the buyer had chosen', async () => {
      const apiMock = (await import('@/services/api')).default
      vi.mocked(apiMock.cart.calculate).mockImplementation(offer([despacho, retiro]))
      sessionStorage.setItem(
        'uvostore_pending_payment',
        JSON.stringify({
          orderId: 7,
          orderNumber: 'ORD-7',
          paymentMethod: 'stripe',
          cartSignature: 'otra',
          total: 5000,
          region: 'Metropolitana de Santiago',
          commune: 'Santiago',
          couponCode: '',
          shippingMethodId: 2,
          customer: { email: 'cliente@test.local', firstName: 'Juan', lastName: 'Pérez', phone: '+56911111111' },
          shippingAddress: { addressLine1: 'Calle 1', city: 'Santiago', state: 'Metropolitana de Santiago', country: 'CL' },
          customerNotes: '',
        }),
      )

      renderCheckout('/checkout?canceled=1')

      expect(await screen.findByRole('radio', { name: /retiro en bodega/i })).toBeChecked()
      expect(useCartStore.getState().totals.total).toBe(5000)
    })
  })

  // Etapa 5 por rubro.
  describe('cómo recibir el pedido', () => {
    async function reachPayment(user: ReturnType<typeof userEvent.setup>) {
      renderCheckout()
      await fillContactStep(user)
      await fillAddressStep(user)
      await screen.findByRole('button', { name: /confirmar pedido/i })
    }

    it('marks the delivery by default and charges the pickup when the buyer picks it', async () => {
      const api = (await import('@/services/api')).default
      vi.mocked(api.cart.calculate).mockImplementation(offer([despacho, retiro]))
      vi.mocked(api.checkout.createOrder).mockReset()
      vi.mocked(api.checkout.createOrder).mockResolvedValue({ orderId: 1, orderNumber: 'ORD-1', total: 5000 })
      const user = userEvent.setup()
      await reachPayment(user)

      const group = screen.getByRole('group', { name: '¿Cómo quieres recibirlo?' })
      expect(within(group).getByRole('radio', { name: /despacho a domicilio/i })).toBeChecked()
      expect(group).toHaveTextContent('Entrega: 2-4 días hábiles')
      expect(group).toHaveTextContent('Av. Matta 1234. Lunes a viernes de 10:00 a 18:00.')

      await user.click(within(group).getByRole('radio', { name: /retiro en bodega/i }))
      await vi.waitFor(() => expect(useCartStore.getState().totals.total).toBe(5000))
      expect(within(group).getByRole('radio', { name: /retiro en bodega/i })).toBeChecked()
      await user.click(screen.getByRole('button', { name: /confirmar pedido/i }))

      await vi.waitFor(() =>
        expect(api.checkout.createOrder).toHaveBeenCalledWith(
          expect.objectContaining({ shippingMethodId: 2, expectedTotal: 5000 }),
        ),
      )
    })

    it('does not let the buyer confirm while the new choice is being priced', async () => {
      const api = (await import('@/services/api')).default
      const answer = offer([despacho, retiro])
      vi.mocked(api.cart.calculate).mockImplementation(answer)
      const user = userEvent.setup()
      await reachPayment(user)

      let reply = () => {}
      vi.mocked(api.cart.calculate).mockImplementation(async (...args) => {
        await new Promise<void>((resolve) => {
          reply = resolve
        })
        return answer(...args)
      })
      await user.click(screen.getByRole('radio', { name: /retiro en bodega/i }))

      expect(screen.getByRole('radio', { name: /retiro en bodega/i })).toBeChecked()
      expect(screen.getByRole('button', { name: /confirmar pedido/i })).toBeDisabled()
      reply()
      await vi.waitFor(() => expect(screen.getByRole('button', { name: /confirmar pedido/i })).toBeEnabled())
    })

    it('shows a single option without asking to choose', async () => {
      const api = (await import('@/services/api')).default
      vi.mocked(api.cart.calculate).mockImplementation(offer([despacho]))
      const user = userEvent.setup()
      await reachPayment(user)

      const section = screen.getByRole('region', { name: 'Cómo recibes tu pedido' })
      expect(section).toHaveTextContent('Despacho a domicilio')
      expect(section).toHaveTextContent('$3.990')
      expect(within(section).queryByRole('radio')).not.toBeInTheDocument()
    })

    // V47.
    it('asks for the delivery day next to the list when confirming without one, and sends the chosen day', async () => {
      const api = (await import('@/services/api')).default
      vi.mocked(api.cart.calculate).mockImplementation(
        offer([{ ...despacho, deliveryDates: ['2027-02-13', '2027-02-15'] }, retiro]),
      )
      vi.mocked(api.checkout.createOrder).mockReset()
      vi.mocked(api.checkout.createOrder).mockResolvedValue({ orderId: 1, orderNumber: 'ORD-1', total: 8990 })
      const user = userEvent.setup()
      await reachPayment(user)

      await user.click(screen.getByRole('button', { name: /confirmar pedido/i }))

      const day = screen.getByLabelText('Día de entrega')
      expect(day).toHaveFocus()
      expect(day).toHaveAccessibleDescription('Elige el día en que quieres recibir tu pedido.')
      expect(api.checkout.createOrder).not.toHaveBeenCalled()

      await user.selectOptions(day, '2027-02-15')
      expect(day).not.toHaveAttribute('aria-invalid')
      await user.click(screen.getByRole('button', { name: /confirmar pedido/i }))

      await vi.waitFor(() =>
        expect(api.checkout.createOrder).toHaveBeenCalledWith(
          expect.objectContaining({ shippingMethodId: 1, deliveryDate: '2027-02-15' }),
        ),
      )
    })

    it('does not send a day for an option that does not ask for one', async () => {
      const api = (await import('@/services/api')).default
      vi.mocked(api.cart.calculate).mockImplementation(offer([despacho]))
      vi.mocked(api.checkout.createOrder).mockReset()
      vi.mocked(api.checkout.createOrder).mockResolvedValue({ orderId: 1, orderNumber: 'ORD-1', total: 8990 })
      const user = userEvent.setup()
      await reachPayment(user)

      expect(screen.queryByLabelText(/Día de/)).not.toBeInTheDocument()
      await user.click(screen.getByRole('button', { name: /confirmar pedido/i }))

      await vi.waitFor(() =>
        expect(api.checkout.createOrder).toHaveBeenCalledWith(expect.objectContaining({ deliveryDate: undefined })),
      )
    })

    it('cannot confirm an option with no days left', async () => {
      const api = (await import('@/services/api')).default
      vi.mocked(api.cart.calculate).mockImplementation(offer([{ ...despacho, deliveryDates: [] }]))
      const user = userEvent.setup()
      await reachPayment(user)

      expect(screen.getByRole('alert')).toHaveTextContent('«Despacho a domicilio» no tiene días disponibles por ahora.')
      expect(screen.getByRole('button', { name: /confirmar pedido/i })).toBeDisabled()
    })

    it('blocks a pickup-only product where there is no pickup, and says why', async () => {
      const api = (await import('@/services/api')).default
      vi.mocked(api.cart.calculate).mockResolvedValue(
        calculation({ shippingAvailable: false, shippingCost: 0, pickupOnlyProductIds: [1] }),
      )
      const user = userEvent.setup()
      await reachPayment(user)

      expect(screen.getByRole('alert')).toHaveTextContent(
        'Producto de prueba solo se retira en tienda, y no hay retiro disponible para Santiago. Vuelve atrás y elige otra comuna.',
      )
      expect(screen.getByRole('button', { name: /confirmar pedido/i })).toBeDisabled()
    })
  })

  it('does not offer to pay again while the payment is still being processed', async () => {
    sessionStorage.setItem('uvostore_pending_payment', JSON.stringify({ orderId: 7, orderNumber: 'ORD-7' }))

    renderCheckout('/checkout?pending=1')

    expect(screen.getByRole('heading', { name: /tu pago está en proceso/i })).toBeInTheDocument()
    expect(screen.getByText('ORD-7')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /seguir mi pedido/i })).toHaveAttribute('href', '/track-order?order=ORD-7')
    expect(screen.queryByRole('button', { name: /confirmar pedido/i })).not.toBeInTheDocument()
  })

  it('shows an empty-cart message and skips the wizard when the cart is empty', () => {
    useCartStore.setState({ items: [] })

    renderCheckout()

    expect(screen.getByText('Tu carrito está vacío')).toBeInTheDocument()
    expect(screen.queryByPlaceholderText('Email')).not.toBeInTheDocument()
  })

  it('refuses to advance with a malformed email, and says why', async () => {
    const user = userEvent.setup()
    renderCheckout()

    await user.type(screen.getByPlaceholderText('Email'), 'esto-no-es-un-email')
    await user.type(screen.getByPlaceholderText('Nombre'), 'Juan')
    await user.type(screen.getByPlaceholderText('Apellido'), 'Pérez')
    await user.type(screen.getByPlaceholderText('Teléfono'), '+56911111111')
    await user.click(screen.getByRole('button', { name: /continuar/i }))

    expect(await screen.findByText('Ingresa un email válido')).toBeInTheDocument()
    // Still on the contact step — the old truthiness check let this through.
    expect(screen.queryByPlaceholderText('Dirección')).not.toBeInTheDocument()
  })

  it('refuses to advance without choosing a region', async () => {
    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)

    await user.type(screen.getByPlaceholderText('Dirección'), 'Calle Falsa 123')
    await user.type(screen.getByPlaceholderText('Ciudad'), 'Santiago')
    await user.type(screen.getByPlaceholderText('Código postal (opcional)'), '8320000')
    await user.click(screen.getByRole('button', { name: /continuar/i }))

    expect(await screen.findByText('Selecciona una región')).toBeInTheDocument()
  })

  it('offers the communes of the chosen region', async () => {
    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)

    expect(screen.queryByLabelText('Comuna')).not.toBeInTheDocument()
    await user.selectOptions(await screen.findByLabelText('Región'), 'Valparaíso')
    const communes = within(await screen.findByLabelText('Comuna')).getAllByRole('option').map((o) => o.textContent)
    expect(communes).toEqual(['Elige una comuna', 'Quilpué', 'Viña del Mar'])
  })

  it('refuses to advance without choosing a commune — it decides the zone', async () => {
    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)

    await user.type(screen.getByPlaceholderText('Dirección'), 'Calle Falsa 123')
    await user.type(screen.getByPlaceholderText('Ciudad'), 'Santiago')
    await user.type(screen.getByPlaceholderText('Código postal (opcional)'), '8320000')
    await user.selectOptions(await screen.findByLabelText('Región'), 'Metropolitana de Santiago')
    await user.click(screen.getByRole('button', { name: /continuar/i }))

    expect(await screen.findByText('Selecciona una comuna')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /confirmar pedido/i })).not.toBeInTheDocument()
  })

  it('clears the commune when the region changes, so it never travels with the wrong region', async () => {
    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)

    await user.selectOptions(await screen.findByLabelText('Región'), 'Metropolitana de Santiago')
    await user.selectOptions(await screen.findByLabelText('Comuna'), 'Santiago')
    await user.selectOptions(screen.getByLabelText('Región'), 'Valparaíso')

    expect(screen.getByLabelText('Comuna')).toHaveValue('')
  })

  it('advances to the address step and back to contact', async () => {
    const user = userEvent.setup()
    renderCheckout()

    await fillContactStep(user)
    expect(screen.getByPlaceholderText('Dirección')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /atrás/i }))
    expect(screen.getByPlaceholderText('Email')).toBeInTheDocument()
  })

  it('only shows payment options enabled in the store config', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.checkout.getConfig).mockResolvedValue({ ...baseConfig, webpayEnabled: true })

    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)
    await fillAddressStep(user)

    expect(screen.getByLabelText(/webpay/i)).toBeInTheDocument()
    expect(screen.queryByLabelText(/tarjeta \(stripe\)/i)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/mercadopago/i)).not.toBeInTheDocument()
    expect(screen.getByLabelText(/transferencia bancaria/i)).toBeInTheDocument()
  })

  it('IMP-07: shows the transfer details when the buyer picks it', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.checkout.getConfig).mockResolvedValue(baseConfig)

    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)
    await fillAddressStep(user)

    await user.click(screen.getByLabelText(/transferencia bancaria/i))
    expect(screen.getByRole('heading', { name: /datos para la transferencia/i })).toBeInTheDocument()
    expect(screen.getByText('Banco Estado')).toBeInTheDocument()
    expect(screen.getByText(/tendrás 48 horas para pagar/i)).toBeInTheDocument()
  })

  it('IMP-07: without transfers or gateways there is nothing to pick, and it says so', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.checkout.getConfig).mockResolvedValue({ ...baseConfig, bankTransfer: null })

    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)
    await fillAddressStep(user)
    expect(screen.queryByLabelText(/transferencia bancaria/i)).not.toBeInTheDocument()
    expect(screen.getByRole('alert')).toHaveTextContent(/no tiene medios de pago/i)
    expect(screen.getByRole('button', { name: /confirmar pedido/i })).toBeDisabled()
  })

  it('sends the destination with the order — the field that used to be missing', async () => {
    const api = (await import('@/services/api')).default
    const confirmation: OrderConfirmation = { orderId: 1, orderNumber: 'ORD-1', total: 5000 }
    vi.mocked(api.checkout.createOrder).mockResolvedValue(confirmation)

    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)
    await fillAddressStep(user)
    await user.click(screen.getByRole('button', { name: /confirmar pedido/i }))

    await vi.waitFor(() => expect(api.checkout.createOrder).toHaveBeenCalled())
    expect(vi.mocked(api.checkout.createOrder).mock.calls[0][0]).toMatchObject({
      region: 'Metropolitana de Santiago',
      commune: 'Santiago',
    })
  })

  // S12. El RUT es opcional y solo sirve para la boleta; uno mal escrito no deja avanzar.
  it('refuses an invalid RUT for the receipt, and says why', async () => {
    const user = userEvent.setup()
    renderCheckout()

    await user.type(screen.getByLabelText('RUT para la boleta (opcional)'), '12.345.678-9')
    await fillContactStep(user)

    expect(await screen.findByText('Ingresa un RUT válido, por ejemplo 12.345.678-5')).toBeInTheDocument()
    expect(screen.queryByPlaceholderText('Dirección')).not.toBeInTheDocument()
  })

  it('sends the RUT for the receipt with the order when the buyer gives one', async () => {
    const api = (await import('@/services/api')).default
    const confirmation: OrderConfirmation = { orderId: 1, orderNumber: 'ORD-1', total: 5000 }
    vi.mocked(api.checkout.createOrder).mockResolvedValue(confirmation)

    const user = userEvent.setup()
    renderCheckout()
    await user.type(screen.getByLabelText('RUT para la boleta (opcional)'), '12.345.678-5')
    await fillContactStep(user)
    await fillAddressStep(user)
    await user.click(screen.getByRole('button', { name: /confirmar pedido/i }))

    await vi.waitFor(() => expect(api.checkout.createOrder).toHaveBeenCalled())
    expect(vi.mocked(api.checkout.createOrder).mock.lastCall?.[0].customer).toMatchObject({ taxId: '12.345.678-5' })
  })

  // En Chile casi nadie conoce su código postal y el envío se cotiza por región y comuna.
  it('lets the buyer order without a postal code', async () => {
    const api = (await import('@/services/api')).default
    const confirmation: OrderConfirmation = { orderId: 1, orderNumber: 'ORD-1', total: 5000 }
    vi.mocked(api.checkout.createOrder).mockResolvedValue(confirmation)

    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)
    await user.type(screen.getByPlaceholderText('Dirección'), 'Calle Falsa 123')
    await user.type(screen.getByPlaceholderText('Ciudad'), 'Santiago')
    await user.selectOptions(await screen.findByLabelText('Región'), 'Metropolitana de Santiago')
    await user.selectOptions(await screen.findByLabelText('Comuna'), 'Santiago')
    await user.click(screen.getByRole('button', { name: /continuar/i }))
    await user.click(await screen.findByRole('button', { name: /confirmar pedido/i }))

    await vi.waitFor(() => expect(api.checkout.createOrder).toHaveBeenCalled())
    // lastCall: los mocks de la API no se limpian entre tests.
    expect(vi.mocked(api.checkout.createOrder).mock.lastCall?.[0].shippingAddress.postalCode ?? '').toBe('')
  })

  it('blocks confirmation when the store does not deliver to the chosen address', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.cart.calculate).mockResolvedValue(calculation({ shippingAvailable: false, shippingCost: 0 }))

    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)
    await fillAddressStep(user)

    expect(await screen.findByText(/no hay envío disponible/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /confirmar pedido/i })).toBeDisabled()
  })

  it('tells the customer when a coupon code is rejected', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.cart.calculate).mockResolvedValue(calculation({ couponApplied: false }))

    const user = userEvent.setup()
    renderCheckout()

    await user.type(screen.getByPlaceholderText('Código de descuento'), 'NO-EXISTE')
    await user.click(screen.getByRole('button', { name: /aplicar/i }))

    expect(await screen.findByText('El código no es válido')).toBeInTheDocument()
  })

  it('confirms a manual order and navigates to the success page', async () => {
    const api = (await import('@/services/api')).default
    const confirmation: OrderConfirmation = { orderId: 1, orderNumber: 'ORD-1', total: 5000 }
    vi.mocked(api.checkout.createOrder).mockResolvedValue(confirmation)

    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)
    await fillAddressStep(user)
    await user.click(screen.getByRole('button', { name: /confirmar pedido/i }))

    await vi.waitFor(() => expect(navigateMock).toHaveBeenCalledWith('/order-success?order=ORD-1&gateway=manual'))
  })

  it('builds and submits the hidden Webpay form when the webpay method is chosen', async () => {
    const api = (await import('@/services/api')).default
    vi.mocked(api.checkout.getConfig).mockResolvedValue({ ...baseConfig, webpayEnabled: true })
    const confirmation: OrderConfirmation = { orderId: 1, orderNumber: 'ORD-1', total: 5000 }
    vi.mocked(api.checkout.createOrder).mockResolvedValue(confirmation)
    const webpayResult: WebpayCreateResult = { token: 'tok_123', url: 'https://webpay.test/init' }
    vi.mocked(api.webpay.create).mockResolvedValue(webpayResult)
    const submitSpy = vi.spyOn(HTMLFormElement.prototype, 'submit').mockImplementation(() => {})

    const user = userEvent.setup()
    renderCheckout()
    await fillContactStep(user)
    await fillAddressStep(user)
    await user.click(screen.getByLabelText(/webpay/i))
    await user.click(screen.getByRole('button', { name: /confirmar pedido/i }))

    await vi.waitFor(() => expect(submitSpy).toHaveBeenCalled())
    const form = submitSpy.mock.contexts[0] as HTMLFormElement
    expect(form.action).toBe('https://webpay.test/init')
    expect((form.elements.namedItem('token_ws') as HTMLInputElement).value).toBe('tok_123')
    expect(navigateMock).not.toHaveBeenCalled()

    submitSpy.mockRestore()
  })
})
