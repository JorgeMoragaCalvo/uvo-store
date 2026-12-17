// Etapa 5 por rubro (docs/plan-tienda-por-rubro.md §6.3). Una ferretería con despacho a $3.990 y retiro gratis en la misma
// zona. Antes se cobraba siempre el más barato sin decir cuál: todos los pedidos salían como retiro, y ni el comprador ni el
// comerciante lo sabían.
//
// El comprador elige cómo recibirlo, un producto «solo retiro» obliga a retirar todo el pedido, y quien vuelve de la pasarela a
// corregir su dirección paga la misma orden con la dirección nueva. El panel dice cómo se entrega cada una.
//
// Las demás pruebas apagan el envío (disableShipping): esta es la única que pasa por las tarifas. Solo en escritorio
// (playwright.config.ts), con una mirada al paso «Pago» en un celular.

import { expect, test, type Page } from '@playwright/test'
import { expectAccessible } from '../support/axe.ts'
import { storeUrl } from '../support/env.ts'
import { enableWebpay } from '../support/gateways.ts'
import { linkIn, waitForMail } from '../support/mail.ts'
import {
  acceptInvitation,
  createProduct,
  createShippingMethod,
  createShippingRate,
  createShippingZone,
  enableBankTransfer,
  openOrder,
  panelSession,
  restorePanelSession,
} from '../support/panel.ts'
import { createStoreViaApi } from '../support/platform.ts'
import { confirmWith, fillCheckoutForms, fillCheckoutUntilPayment, openProduct, trackOrder, type Buyer } from '../support/storefront.ts'

test.describe.configure({ mode: 'serial' })

const SLUG = 'ferreteria'
const STORE_NAME = 'Ferretería E2E'
const OWNER_EMAIL = `duena-${SLUG}@e2e.test`
const PASSWORD = 'Clave-E2e-Ferreteria-2026'
const REGION = 'Metropolitana de Santiago'
const DELIVERY = 'Despacho a domicilio'
const PICKUP = 'Retiro en bodega'
const PICKUP_INSTRUCTIONS = 'Av. Matta 1234, Santiago. Lunes a viernes de 10:00 a 18:00.'
const HAMMER = { name: 'Martillo carpintero', sku: 'FER-MAR-01', price: 10000, stock: 20 }
const CEMENT = { name: 'Cemento 25 kg', sku: 'FER-CEM-01', price: 5000, stock: 20 }
// Una tienda nueva suma el 19 % de IVA: el martillo son $11.900, y $15.890 con el despacho.
const WITH_DELIVERY = '$15.890'
const WITH_PICKUP = '$11.900'

/** Lo que van dejando los pasos. */
const shop = { session: '', delivered: '', pickedUp: '', cement: '', corrected: '' }

function buyer(suffix: string): Buyer {
  return {
    email: `comprador-${SLUG}-${suffix}@e2e.test`,
    firstName: 'Marcela',
    lastName: 'Fuentes',
    phone: '+56955555555',
    address: 'Los Aromos 321',
    city: 'Santiago',
    postalCode: '8320000',
    region: REGION,
    commune: 'Santiago',
  }
}

function deliveryChoice(page: Page) {
  return page.getByRole('group', { name: '¿Cómo quieres recibirlo?' })
}

/** Confirma con transferencia en el paso «Pago» ya abierto. Devuelve el número de pedido. */
async function payByTransfer(page: Page): Promise<string> {
  await page.getByLabel('Transferencia bancaria').check()
  await page.getByRole('button', { name: 'Confirmar Pedido' }).click()
  await expect(page.getByRole('heading', { name: 'Recibimos tu pedido' })).toBeVisible()
  const orderNumber = new URL(page.url()).searchParams.get('order') ?? ''
  expect(orderNumber).toMatch(/^ORD-/)
  return orderNumber
}

test('preparación: despacho pagado y retiro gratis en la misma zona', async ({ page }, testInfo) => {
  test.setTimeout(120_000)
  const created = await createStoreViaApi({ slug: SLUG, storeName: STORE_NAME, adminName: 'Dueña Ferretería', adminEmail: OWNER_EMAIL })
  expect(created.status, created.text).toBe(200)
  const invitation = await waitForMail(OWNER_EMAIL, `Te invitaron a administrar ${STORE_NAME}`)
  await acceptInvitation(page, linkIn(invitation, '/admin/aceptar-invitacion?token='), PASSWORD)
  shop.session = await panelSession(page)

  await enableBankTransfer(page, SLUG)
  await enableWebpay(page, SLUG)
  await createProduct(page, SLUG, HAMMER)

  // Antes de tener un retiro, el panel avisa que un producto «solo retiro» no se podría comprar.
  await page.goto(storeUrl(SLUG, '/admin/products/new'))
  await page.getByRole('switch', { name: 'Solo retiro en tienda' }).click()
  await expect(page.getByText('Nadie podrá comprar este producto hasta que crees uno')).toBeVisible()
  await expectAccessible(page, testInfo, 'producto-despacho')

  await createShippingZone(page, SLUG, REGION)
  await createShippingMethod(page, SLUG, { name: DELIVERY, code: 'despacho', minDays: 2, maxDays: 4 })
  await createShippingMethod(page, SLUG, { name: PICKUP, code: 'retiro', pickup: true, description: PICKUP_INSTRUCTIONS, minDays: 0, maxDays: 0 })
  await createShippingRate(page, SLUG, { method: DELIVERY, zone: `Zona ${REGION}`, name: 'Despacho RM', amount: 3990 })
  await createShippingRate(page, SLUG, { method: PICKUP, zone: `Zona ${REGION}`, name: 'Retiro RM' })

  await createProduct(page, SLUG, { ...CEMENT, weight: 25, pickupOnly: true })
})

test('el despacho viene marcado, y se cobra', async ({ page }, testInfo) => {
  const who = buyer('despacho')
  await openProduct(page, SLUG, HAMMER.name)
  await fillCheckoutUntilPayment(page, who)

  const choice = deliveryChoice(page)
  await expect(choice.getByRole('radio', { name: new RegExp(DELIVERY) })).toBeChecked()
  await expect(choice).toContainText('Entrega: 2-4 días hábiles')
  await expect(choice).toContainText('Listo para retirar: el mismo día')
  await expect(choice).toContainText(PICKUP_INSTRUCTIONS)
  await expect(page.getByText(WITH_DELIVERY)).toBeVisible()
  await expectAccessible(page, testInfo, 'checkout-entrega')

  const desktop = page.viewportSize()
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(choice).toBeVisible()
  // Nada se sale por el costado: en el celular, la página no se desplaza hacia el lado.
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0)
  await testInfo.attach('checkout-entrega-celular.png', { body: await page.screenshot({ fullPage: true }), contentType: 'image/png' })
  if (desktop) await page.setViewportSize(desktop)

  shop.delivered = await payByTransfer(page)
  const mail = await waitForMail(who.email, shop.delivered)
  expect(mail.body).toContain(`Entrega: ${DELIVERY}`)
})

test('al elegir el retiro baja el total, y el pedido dice dónde retirarlo', async ({ page }, testInfo) => {
  const who = buyer('retiro')
  await openProduct(page, SLUG, HAMMER.name)
  await fillCheckoutUntilPayment(page, who)
  await expect(page.getByText(WITH_DELIVERY)).toBeVisible()

  await deliveryChoice(page).getByRole('radio', { name: new RegExp(PICKUP) }).check()
  await expect(page.getByText(WITH_PICKUP)).toBeVisible()
  await expect(page.getByText(WITH_DELIVERY)).toHaveCount(0)
  shop.pickedUp = await payByTransfer(page)

  await trackOrder(page, SLUG, shop.pickedUp)
  await expect(page.getByText(PICKUP, { exact: true })).toBeVisible()
  await expect(page.getByText(PICKUP_INSTRUCTIONS)).toBeVisible()
  await expectAccessible(page, testInfo, 'seguimiento-retiro')

  const mail = await waitForMail(who.email, shop.pickedUp)
  expect(mail.body).toContain(`Entrega: ${PICKUP}`)
  expect(mail.body).toContain(PICKUP_INSTRUCTIONS)
})

test('un producto solo retiro deja todo el pedido para retirar', async ({ page }, testInfo) => {
  await openProduct(page, SLUG, HAMMER.name)
  await expect(page.getByText('Solo retiro en tienda.')).toHaveCount(0)
  await page.getByRole('button', { name: 'Agregar al Carrito' }).click()

  await openProduct(page, SLUG, CEMENT.name)
  await expect(page.getByText('Solo retiro en tienda.')).toBeVisible()
  await expectAccessible(page, testInfo, 'producto-solo-retiro')
  await page.getByRole('button', { name: 'Agregar al Carrito' }).click()

  await page.goto(storeUrl(SLUG, '/cart'))
  // Solo la línea del cemento.
  await expect(page.getByText('Solo retiro en tienda', { exact: true })).toHaveCount(1)

  await page.getByRole('link', { name: 'Finalizar Compra' }).click()
  await fillCheckoutForms(page, buyer('cemento'))
  await expect(page.getByText(`${CEMENT.name} solo se retira en tienda, así que todo el pedido se retira.`)).toBeVisible()
  const delivery = page.getByRole('region', { name: 'Cómo recibes tu pedido' })
  await expect(delivery).toContainText(PICKUP)
  await expect(page.getByText(DELIVERY)).toHaveCount(0)
  shop.cement = await payByTransfer(page)
})

// Antes la dirección corregida nunca llegaba al servidor: la tienda iba directo a pagar la orden guardada.
test('corregir la dirección al volver de la pasarela cambia la misma orden', async ({ page }) => {
  await openProduct(page, SLUG, HAMMER.name)
  await fillCheckoutUntilPayment(page, buyer('corrige'))
  const first = await confirmWith(page, 'Webpay')
  await page.getByRole('button', { name: 'Anular' }).click()
  await expect(page).toHaveURL(/\/checkout\?canceled=1$/)

  await expect(page.getByRole('heading', { name: 'Pago', level: 2 })).toBeVisible()
  await page.getByRole('button', { name: 'Atrás' }).click()
  await page.getByPlaceholder('Dirección', { exact: true }).fill('Los Aromos 999')
  await page.getByRole('button', { name: 'Continuar' }).click()
  shop.corrected = await confirmWith(page, 'Webpay')
  expect(shop.corrected).toBe(first)

  await page.getByRole('button', { name: 'Pagar', exact: true }).click()
  await expect(page.getByText('¡Gracias por tu compra!')).toBeVisible()
})

test('el panel dice cómo se entrega cada pedido', async ({ page }, testInfo) => {
  await restorePanelSession(page, SLUG, shop.session)

  await openOrder(page, SLUG, shop.delivered)
  await expect(page.getByText(DELIVERY, { exact: true })).toBeVisible()
  await expect(page.getByText('Dirección de envío')).toBeVisible()

  for (const orderNumber of [shop.pickedUp, shop.cement]) {
    await openOrder(page, SLUG, orderNumber)
    await expect(page.getByText(PICKUP, { exact: true })).toBeVisible()
    await expect(page.getByText('no lo despaches a su dirección')).toBeVisible()
    await expect(page.getByText('Dirección del comprador')).toBeVisible()
  }
  await expectAccessible(page, testInfo, 'orden-retiro')
  // Con el mouse encima el fondo es más oscuro: se espera a que termine la transición y se revisa también.
  const cancel = page.getByRole('button', { name: 'Cancelar orden' })
  await cancel.hover()
  await cancel.evaluate((button) => Promise.all(button.getAnimations().map((animation) => animation.finished)))
  await expectAccessible(page, testInfo, 'orden-cancelar', '[data-variant="destructive"]')

  await openOrder(page, SLUG, shop.corrected)
  await expect(page.getByText('Los Aromos 999')).toBeVisible()
  await expect(page.getByText('Los Aromos 321')).toHaveCount(0)
})
